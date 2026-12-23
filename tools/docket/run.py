#!/usr/bin/env python3
"""Watch a running sentence in the Docket of a packaged client on a packaged dedicated server.

Server and client each write down one line per tick: the sentence clocks the server holds, and the number the open Docket
draws. This joins them by game time. The run covers an open screen, closing and reopening it, a reconnect, a server
restart and a second sentence watched to its end, then the repair commands on the console and one more restart.
--upgrade-crime swaps the mod jar before the repair, so an old version's own closed cases are what gets repaired.
Everything happens in a new directory; no existing server or world is touched. The client half is tools/gameplay/run_client.py.
"""
import argparse
import csv
import json
from pathlib import Path
import re
import shutil
import socket
import subprocess
import sys
import time
import hashlib
import uuid

HERE = Path(__file__).resolve().parent
VILLAGE = 'minecraft:overworld/1'


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    for name in ('work', 'server-install', 'server-args', 'eula', 'install', 'crime', 'harness', 'mca', 'xvfb'):
        p.add_argument('--' + name, type=Path, required=True)
    for name in ('loader', 'minecraft', 'java', 'display'):
        p.add_argument('--' + name, required=True)
    for name in ('architectury', 'geckolib', 'upgrade-crime'):
        p.add_argument('--' + name, type=Path)
    a = p.parse_args()
    work = a.work.resolve()
    if work.exists():
        p.error('Refusing to reuse a previous test directory')
    if 'eula=true' not in a.eula.read_text().lower():
        p.error('Existing EULA acceptance is required')
    server = work / 'server'
    (server / 'mods').mkdir(parents=True)
    (server / 'config').mkdir()
    (server / 'libraries').symlink_to((a.server_install / 'libraries').resolve(strict=True), target_is_directory=True)
    shutil.copy2(a.eula, server / 'eula.txt')
    (server / 'config/mca.json').write_text(json.dumps({'version': 1 if a.minecraft == '1.20.1' else 2,
                                                        'launchIntoDestiny': False}))
    shutil.copy2(a.crime, server / 'mods/mcacrime.jar')
    for jar in filter(None, (a.harness, a.mca, a.architectury, a.geckolib)):
        shutil.copy2(jar.resolve(strict=True), server / 'mods' / jar.name)
    with socket.socket() as sock:
        sock.bind(('127.0.0.1', 0))
        port = sock.getsockname()[1]
    (server / 'server.properties').write_text(
        f'online-mode=false\nserver-ip=127.0.0.1\nserver-port={port}\nlevel-type=minecraft:flat\n'
        'generate-structures=false\nview-distance=2\nsimulation-distance=2\nspawn-protection=0\n'
        'enforce-secure-profile=false\ndifficulty=peaceful\nspawn-npcs=false\nspawn-animals=false\n')
    who = str(uuid.UUID(bytes=hashlib.md5(b'OfflinePlayer:CrimeQa').digest(), version=3))
    (server / 'ops.json').write_text(json.dumps([{'uuid': who, 'name': 'CrimeQa', 'level': 4, 'bypassesPlayerLimit': False}]))

    def serve(phase, body):
        path = server / f'console-{phase}.log'
        with path.open('w') as log:
            proc = subprocess.Popen([a.java, '-Xmx2G', '@' + str(a.server_args.resolve()), 'nogui'], cwd=server,
                                    stdin=subprocess.PIPE, stdout=log, stderr=log, text=True)
            read = lambda: path.read_text(errors='replace')
            try:
                deadline = time.monotonic() + 180
                while 'Done (' not in read():
                    if proc.poll() is not None or time.monotonic() > deadline:
                        raise RuntimeError(f'Server failed to start: {path}')
                    time.sleep(.25)

                def say(line):
                    start = len(read())
                    proc.stdin.write(line + '\n')
                    proc.stdin.flush()
                    time.sleep(2)
                    said = [re.sub(r'^.*?DedicatedServer/?\]?: ?', '', row) for row in read()[start:].splitlines()]
                    print(f'> {line}')
                    print('\n'.join('  ' + row for row in said if row), flush=True)
                    return '\n'.join(said)
                body(say)
                proc.stdin.write('stop\n')
                proc.stdin.flush()
                if proc.wait(timeout=90):
                    raise RuntimeError(f'Server shutdown failed: {path}')
            finally:
                if proc.poll() is None:
                    proc.kill()
                    proc.wait()

    def client(phase, role):
        command = [sys.executable, str(HERE.parent / 'gameplay/run_client.py'), '--work', str(work / f'client-{phase}'),
                   '--server', f'127.0.0.1:{port}', '--role', role, '--timeout', '420', '--heap', '3G']
        for key in ('install', 'crime', 'harness', 'mca', 'architectury', 'geckolib', 'xvfb', 'loader', 'minecraft',
                    'java', 'display'):
            if getattr(a, key):
                command += ['--' + key, str(getattr(a, key))]
        subprocess.run(command, check=True)

    serve(0, lambda say: client(0, 'docket'))
    serve(1, lambda say: client(1, 'docket-resume'))
    if a.upgrade_crime:
        shutil.copy2(a.upgrade_crime, server / 'mods/mcacrime.jar')
    if a.upgrade_crime or 'pauseKey' in str(subprocess.run(
            ['javap', '-cp', str(a.crime), 'dev.otectus.mcacrime.ledger.CaseAccessPolicy$DetailView'],
            capture_output=True, text=True).stdout):
        def repair(say):
            say(f'crime cases repair diagnose "{VILLAGE}"')
            shown = say(f'crime cases repair apply stale_sentence_link scope={VILLAGE}')
            confirm = re.search(r'/(crime cases repair apply .*--confirm \w+)', shown)
            if confirm:
                say(confirm.group(1))
            say(f'crime cases repair apply stale_sentence_link scope={VILLAGE}')
        serve(2, repair)
        serve(3, lambda say: say(f'crime cases repair diagnose "{VILLAGE}"'))
    else:
        serve(2, lambda say: say(f'crime cases repair diagnose "{VILLAGE}"'))
    report(work)


def report(work):
    """Per step: how far the drawn number was from the server's, how much it moved, and how many details were sent."""
    clocks = {}
    for row in csv.reader((work / 'server/docket-server.csv').open()):
        clocks[int(row[0])] = {row[i]: row[i + 1:i + 5] for i in range(1, len(row), 5)}
    for phase in (0, 1):
        steps = {}
        for row in csv.reader((work / f'client-{phase}/docket-client.csv').open()):
            steps.setdefault((row[1], row[2]), []).append(row)
        for (step, name), rows in steps.items():
            gaps = [int(r[3]) - int(clocks[int(r[0])][name][0]) for r in rows
                    if int(r[0]) in clocks and clocks[int(r[0])][name][0] != '-']
            print(f'client {phase} {step:12} {name:7} ticks={len(rows):5} drawn {rows[0][3]:>5} -> {rows[-1][3]:>5}'
                  f'  drawn-server min={min(gaps, default="-")} max={max(gaps, default="-")}'
                  f'  status {rows[0][4]} -> {rows[-1][4]}  pause={rows[-1][6] or "-"}'
                  f'  details={int(rows[-1][7]) - int(rows[0][7])}')
    times = sorted(clocks)
    for name in ('first', 'second', 'away', 'other'):
        track = [(t, clocks[t][name]) for t in times if name in clocks[t]]
        changes = [f'{t}:{v[2]},cell={v[3]},left={v[0]}' for (t, v), (_, last) in zip(track[1:], track) if v[2:] != last[2:]]
        loaded = [v[1] for _, v in track if v[0] != '-']
        print(f'server {name:7} first left={track[0][1][0]} last left={track[-1][1][0]} loaded ticks={loaded.count("true")}'
              f' unloaded ticks={loaded.count("false")} transitions={changes}')


if __name__ == '__main__':
    main()
