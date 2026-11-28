# Icy's Better Horses: Endurance (v1.0.1)

Fabric 1.21.1 addon for Icy's Better Horses. Adds Wind (short-term breath), Endurance (long-term fatigue), hidden Fullness, per-item wagon weight, road speed and camp recovery.

**No HUD.** All feedback is in the world: breath puffs, sweat, coat mist, snorts and hoof stomps. Random idle horse sounds are muted, so every sound means something.

## Commands (op level 2)
- `/adnhorse set <option> <value>`: change any tuning value. It takes effect right away and is saved.
- `/adnhorse get global <option>`: show an option's current and default value.
- `/adnhorse default <option|all>`: reset to default.
- `/adnhorse reload`: reload `config/icys-endurance.json` after editing it by hand.
- `/adnhorse get now <wind|endurance|fullness|nerves|weight|load|gait|road|recovery|adrenaline|all>`: show live stats for the horse you're riding or the nearest one.
