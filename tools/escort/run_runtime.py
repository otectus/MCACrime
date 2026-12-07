#!/usr/bin/env python3
"""Disposable production Forge NPC-escort observation; optional extra phases reopen the same world.

Each phase starts a fresh server process in one work directory. --crime-jar may be repeated once per phase,
so a world stranded by one build can be reopened by another (the 0.9.3 recovery check).
"""
import argparse, hashlib, json, pathlib, shutil, subprocess, sys

p = argparse.ArgumentParser(description=__doc__)
p.add_argument('--work', type=pathlib.Path, required=True)
p.add_argument('--forge-server', type=pathlib.Path, required=True)
p.add_argument('--mca', type=pathlib.Path, required=True)
p.add_argument('--architectury', type=pathlib.Path, required=True)
p.add_argument('--geckolib', type=pathlib.Path, required=True)
p.add_argument('--harness', type=pathlib.Path, required=True)
p.add_argument('--crime-jar', type=pathlib.Path, action='append', required=True)
p.add_argument('--extra-mod', type=pathlib.Path, action='append', default=[])
p.add_argument('--scenario', default='permanent')
p.add_argument('--phases', type=int, default=1)
p.add_argument('--deadline', type=int, default=2400)
p.add_argument('--stop-after', type=int, default=60)
p.add_argument('--time', type=int, default=-1)
p.add_argument('--after', default='none')
p.add_argument('--wall', type=int, default=900)
p.add_argument('--java', default='/usr/lib/jvm/java-17-openjdk/bin/java')
p.add_argument('--eula', type=pathlib.Path, default=pathlib.Path('run/eula.txt'))
p.add_argument('--common-config', type=pathlib.Path)
a = p.parse_args()

w = a.work.resolve()
if w.exists():
    p.error('Refusing to reuse ' + str(w))
w.mkdir(parents=True)
libs = (a.forge_server / 'libraries').resolve(strict=True)
(w / 'libraries').symlink_to(libs, target_is_directory=True)
(w / 'mods').mkdir()
(w / 'config').mkdir()
(w / 'config/mca.json').write_text(json.dumps({'version': 1, 'launchIntoDestiny': False}))
if a.common_config:
    shutil.copy2(a.common_config.resolve(strict=True), w / 'config/mcacrime-common.toml')
else:
    (w / 'config/mcacrime-common.toml').write_text('[debug]\n\tdebugLogging = true\n')
assert 'eula=true' in a.eula.read_text().lower()
shutil.copy2(a.eula, w / 'eula.txt')
(w / 'server.properties').write_text(
    'online-mode=false\nserver-ip=127.0.0.1\nserver-port=0\nlevel-type=minecraft:flat\ngenerate-structures=false\n'
    'view-distance=4\nsimulation-distance=4\nspawn-protection=0\ndifficulty=peaceful\n'
    'generator-settings={"layers":[{"block":"minecraft:bedrock","height":1},{"block":"minecraft:dirt","height":2},'
    '{"block":"minecraft:grass_block","height":1}],"biome":"minecraft:plains"}\n')
launch = list(libs.glob('net/minecraftforge/forge/1.20.1-*/unix_args.txt'))
assert len(launch) == 1
for jar in [a.mca, a.architectury, a.geckolib, a.harness, *a.extra_mod]:
    shutil.copy2(jar.resolve(strict=True), w / 'mods' / jar.name)
print('Escort evidence:', w, flush=True)
failed = False
for phase in range(a.phases):
    crime = a.crime_jar[min(phase, len(a.crime_jar) - 1)].resolve(strict=True)
    for old in (w / 'mods').glob('mcacrime-*.jar'):
        old.unlink()
    shutil.copy2(crime, w / 'mods' / crime.name)
    (w / f'artifacts-{phase}.json').write_text(json.dumps(
        {f.name: hashlib.sha256(f.read_bytes()).hexdigest() for f in sorted((w / 'mods').iterdir())}, indent=2))
    result = w / 'runtime-results.txt'
    if result.exists():
        result.unlink()
    cmd = [a.java, '-Xmx3G', f'-Descort.scenario={a.scenario}', f'-Descort.phase={phase}',
           f'-Descort.deadline={a.deadline}', f'-Descort.stopAfter={a.stop_after}', f'-Descort.time={a.time}', f'-Descort.after={a.after}',
           '@libraries/' + str(launch[0].relative_to(libs)), 'nogui']
    with (w / f'console-{phase}.log').open('w') as log:
        proc = subprocess.Popen(cmd, cwd=w, stdout=log, stderr=log)
        try:
            code = proc.wait(timeout=a.wall)
        except subprocess.TimeoutExpired:
            proc.kill(); proc.wait()
            sys.exit(f'Runtime timeout in phase {phase}: {w}')
    if not result.exists():
        sys.exit(f'Phase {phase} produced no results ({code}): {w}/console-{phase}.log')
    report = result.read_text()
    (w / f'results-{phase}.txt').write_text(report)
    print(f'--- phase {phase} ({crime.name})\n' + report, flush=True)
    failed |= 'FAIL ' in report or 'COMPLETE ' not in report
sys.exit(1 if failed else 0)
