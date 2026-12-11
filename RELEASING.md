# Publier une mise à jour de Lisyx TV

Les apps installées cherchent leurs mises à jour dans les releases GitHub de
`lisyx-media/lisyx-tv-nuvio`. Le canal se règle dans Paramètres → À propos.

| Version          | Release GitHub | Canal bêta | Canal stable |
|------------------|----------------|------------|--------------|
| `0.2.0-beta.1`   | pre-release    | oui        | non          |
| `0.2.0`          | release        | oui        | oui          |

Une app bêta passe toute seule à la stable du même numéro (`0.2.0-beta.3` → `0.2.0`).
Une app installée depuis une bêta suit le canal bêta par défaut ; depuis une stable, le canal stable.

## Publier

```bash
scripts/lisyx-release.sh 0.1.0-beta.2   # bêta
scripts/lisyx-release.sh 0.1.0          # stable
```

Le script écrit `version.properties`, commite, pose le tag `vX` et pousse la branche et le tag.
GitHub Actions (`.github/workflows/lisyx-release.yml`) construit alors les APK signés et crée
la release, avec un APK par ABI et un universel (environ 30 min, onglet Actions du dépôt).

Secrets du dépôt utilisés par le workflow : `TMDB_API_KEY`, `LISYX_KEYSTORE_BASE64`,
`LISYX_KEYSTORE_PASSWORD`.

## Clé de signature

La clé est dans `~/.lisyx` (`lisyx-tv-release.jks` et `lisyx-tv-signing.properties`), hors du dépôt,
et en copie dans les secrets GitHub. Un build release local la trouve tout seul.
**Sauvegardez ce dossier** : sans cette clé, Android refuse d'installer les mises à jour
par-dessus l'app existante, et tout le monde doit désinstaller puis réinstaller.
