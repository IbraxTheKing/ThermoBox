# Branches et versions

ThermoBox suit un **cycle mensuel** : les nouvelles fonctionnalités vont dans la prochaine version
mensuelle ; les corrections de bugs et de sécurité peuvent être reportées sur les versions stables et
LTS encore prises en charge.

## Branches

| Préfixe | Rôle | Part de | Fusionne dans |
|---|---|---|---|
| `dev/` (`dev`, `dev/27.1`) | Développement de la prochaine version : fonctionnalités et améliorations, avant publication | | `main` à la publication |
| `feature/` | Une nouvelle fonctionnalité de la prochaine version mensuelle | la branche `dev/` visée | cette branche `dev/` |
| `hotfix/` | Correction d'un bug de la dernière version stable, compatible avec elle | la version stable | la stable, puis reportée vers `dev/` quand c'est utile |
| `security/` | Correction d'une vulnérabilité, compatible avec la stable visée | la version stable | la stable, et `dev/` **dès que possible** |
| `release/` (`release/26.10`) | Versions à support long (LTS) : jamais de nouvelle fonctionnalité, seulement les correctifs de bugs et de sécurité compatibles | | |
| `dhotfix/` | Correction d'un bug de la branche `dev/` (pas encore publié en stable) | `dev/` | `dev/` |
| `dsecurity/` | Correctif de sécurité de la branche `dev/` | `dev/` | `dev/` |

Règles :

- pas de développement directement sur `release/`, `main` ou `dev/` : toujours une branche à préfixe et
  une pull request ;
- un correctif s'applique à toutes les versions encore prises en charge qu'il concerne, puis revient
  vers `dev/` pour ne pas réapparaître ;
- une fonctionnalité ne va que dans la prochaine version mensuelle, jamais dans une stable ou une LTS,
  sauf décision explicite.

## Numérotation

`AA.M.PATCH`, éventuellement suivi d'une prépublication.

- `AA` : année, deux chiffres ; `M` : mois, **sans zéro devant depuis 27.1** (`27.1`, pas `27.01`) ;
- `PATCH` : correctif, `0` pour la première version du mois. Sans correctif, `27.1` vaut `27.1.0` ;
- l'ancienne écriture (`27.01.0`) est toujours lue : c'est la même version.

| Version | Signification |
|---|---|
| `26.10.0` | Première version stable d'octobre 2026 (série `26.10`) |
| `26.10.1` | Correctif de la série 26.10 |
| `27.1.0` | Première version stable de janvier 2027 |
| `27.1.0-nightly.N` | Développement, chaque nuit depuis `dev/` |
| `27.1.0-alpha.N`, `-beta.N`, `-rc.N` | Préversions : tests, retours, puis validation finale |
| `26.10.8-lts` | Version à support long de la série 26.10 (branche `release/26.10`) |
| `27.1.0-lts` | Version à support long de la série 27.1 (branche `release/27.1`) |

Ordre : nightly < alpha < beta < rc < stable ; une LTS vient après la stable du même numéro.
Une **série** (`26.10`) regroupe des versions compatibles entre elles : passer d'une série à une autre
est une mise à jour fonctionnelle (la base peut changer).

## Versions à support long (LTS)

| Série | Branche | Prise en charge jusqu'à |
|---|---|---|
| **27.1** | `release/27.1` | **fin janvier 2028** (1 an) |
| 26.10 | `release/26.10` | la date annoncée dans ses notes |

Une LTS ne reçoit que des correctifs de bugs et de sécurité. Deux choses avancent sans elle et restent
compatibles avec elle pendant toute sa durée :

- **PluginEngine** : la 27.1 LTS peut recevoir un moteur plus récent (27.2, 27.3…), voir
  [Plugins serveur](Plugins-serveur). Ses plugins continuent de marcher ;
- **les clients** : ils suivent leur propre rythme et parlent à toutes les versions prises en charge.

## Tags

Chaque version publiée a un tag Git égal à son numéro, **sans préfixe `v`** : `26.10.0`,
`27.1.0-beta.1`. Un tag ne se déplace jamais et ne se réutilise pas.
