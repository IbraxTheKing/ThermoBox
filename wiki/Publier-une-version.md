# Publier une version

## Cycle mensuel

1. **Développement** : fonctionnalités dans des branches `feature/`, fusionnées dans `dev/`.
2. **Stabilisation** : nightly chaque nuit, puis bêtas.
3. **Validation finale** : une ou plusieurs RC.
4. **Publication stable** : la version stable, avec son tag.
5. **Maintenance** : correctifs publiés en versions correctives, reportés sur les branches stables et LTS concernées.

## Workflows

| Workflow | Déclenchement | Ce qu'il publie |
|---|---|---|
| `nightly.yml` | chaque nuit (02:00 UTC), ou à la main | `AA.M.0-nightly.N` depuis `dev/AA.M`, sinon `dev` ; rien s'il n'y a pas de nouveau commit |
| `prerelease.yml` (**Beta / RC**) | Actions → *Run workflow* : `beta` ou `rc`, la branche, des notes | `AA.M.0-beta.N` / `-rc.N` |
| `release.yml` | une version publiée à la main sur GitHub (tag `AA.M.PATCH`) | joint `RestServer.jar`, `base.jar`, `JsfClient.war` et `SOURCE.txt` |
| `docker-image.yml` | après chacun des trois | `ghcr.io/ibraxtheking/thermobox:<version>` (amd64, arm64) |

Le numéro de version est inscrit dans le build (`-Dthermobox.version`), avec **d'où il vient**
(`-Dthermobox.source`, `-Dthermobox.commit`). Les notes de chaque version reçoivent un tableau
« D'où vient cette version » (dépôt, commit, branche, archive des sources, run, licence), écrit par
`scripts/provenance.sh` : sous les notes écrites à la main pour une stable.

## Écrire les notes d'une version

Le serveur lit les notes pour avertir l'ADMIN avant l'installation :

- une section `## Migration` (ou des lignes `Migration : …`) liste ce qu'il faut faire à la main ;
- le mot **incompatible** signale une version incompatible ;
- une ligne dit si l'on peut revenir en arrière après l'avoir installée :

  ```
  Rétrocompatibilité : non
  ```

  (ou `oui` ; aussi `Retour arrière : possible / impossible`, `Rollback: yes / no`,
  `Backward compatible: yes / no`). Mettez `non` dès qu'une version change la base d'une façon que les
  précédentes ne suivraient pas. Sans cette ligne, rien n'est affirmé (« retour arrière non garanti »).
