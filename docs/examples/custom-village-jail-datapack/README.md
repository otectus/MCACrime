# Custom Village Jail Datapack Example (1.21.1 NeoForge)

This example datapack shows how pack makers can:
1. Classify third-party or custom settlements under a specific style, search radius, elevation mode, or jail template override (`data/<namespace>/mcacrime/village_rules/*.json`).
2. Exclude non-civilian ruins or outposts from automatic jail commissioning (`"exclude": true`).
3. Define a custom 2-cell editable jail template (`data/<namespace>/mcacrime/jail_templates/*.json`).

## Installation & Testing

1. Copy the `custom-village-jail-datapack/` folder into `<world>/datapacks/` (or load it globally via Paxi / Open Loader / KubeJS).
2. Run `/reload` (or create a fresh world).
3. Inspect loaded pack rules and templates as an operator:
   - `/crime validate` — checks loaded jail templates and village rules with zero startup/reload crashes on malformed packs (bad entries are logged cleanly as warnings and fall back safely to built-in rules).
   - `/crime facility settlements` — lists discovered settlements, resolved provider IDs, styles, pending reasons, and assigned jails.
   - `/crime facility commission` — tests building the matched jail template at the settlement you are standing in.

## Notes
- `pack_format` is `48` for Minecraft 1.21.1 (NeoForge). If using this datapack on 1.20.1 (Forge), change `pack_format` to `15`.
- `template` and `compact_template` expect full `<namespace>:<path>` IDs matching files under `data/<namespace>/mcacrime/jail_templates/<path>.json`.
- Malformed or missing template IDs safely fall back to the settled biome/style's built-in compact/standard jail template.
