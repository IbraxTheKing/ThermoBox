# Petites machines

Raspberry Pi, NAS, ancien PC, plus petit serveur chez un hébergeur : ThermoBox et sa base tiennent dans **environ 250 Mo de mémoire** avec les réglages ci-dessous.

## Mesures

Un demi-cœur pour le serveur, un demi-cœur pour MySQL, 24 salles et boîtiers avec un an de mesures. La CI refait ces mesures à chaque changement (`scripts/check-small-server.sh`) :

| | Réglages par défaut | `compose.small.yml` |
|---|---|---|
| Serveur, au repos | 124 Mo | **85 Mo** |
| Serveur, après la charge | 203 Mo | **122 Mo** |
| MySQL, au repos | 259 Mo | **127 Mo** |
| MySQL, après la charge | 302 Mo | **127 Mo** |
| Total, après la charge | 505 Mo | **249 Mo** |
| Démarrage | 7 s | **5 s**, puis 3 s |
| Processeur au repos | 0,6 % d'un cœur | **0,2 %** |
| 5 personnes : 95 % des réponses en moins de | 94 ms | **16 ms** |
| 30 personnes : 95 % des réponses en moins de | 85 ms | **17 ms** |

Machine de la CI (x86) limitée à un demi-cœur : un Raspberry Pi répondra moins vite, avec la même mémoire.

## Avec Docker

```bash
docker compose -f docker-compose.yml -f compose.small.yml up -d
```

Pour ne pas y repenser, dans `.env` : `COMPOSE_FILE=docker-compose.yml:compose.small.yml`.

| Variable de `.env` | Défaut | Rôle |
|---|---|---|
| `REST_SMALL_MEMORY` | `256m` | Mémoire au plus du serveur |
| `MYSQL_SMALL_MEMORY` | `320m` | Mémoire au plus de MySQL |
| `MYSQL_SMALL_BUFFER_POOL` | `32M` | Données gardées en mémoire par MySQL ; `64M` si l'historique est long |

Sur une base existante, ces réglages s'ajoutent et se retirent sans rien perdre. `--skip-log-bin` coupe le journal binaire de MySQL (moitié moins d'écritures, ce qui ménage une carte SD) : ne l'utilisez pas si vous répliquez la base ; les sauvegardes de ThermoBox n'en ont pas besoin.

## Sans Docker

Le fichier [`small.jvmopts`](https://github.com/IbraxTheKing/ThermoBox/blob/dev/docker/rest/small.jvmopts) du dépôt :

```bash
THERMOBOX_DB_POOL_SIZE=5 java @small.jvmopts -jar RestServer.jar
```

Ajoutez `-XX:+AutoCreateSharedArchive -XX:SharedArchiveFile=server.jsa` pour des démarrages plus rapides à partir du deuxième.

## Ce que changent ces réglages

- **Un ramasse-miettes simple** (Serial) et 96 Mo de tas au plus : G1, celui par défaut, prend de la mémoire pour lui.
- **Le compilateur rapide seulement** (C1) : beaucoup moins de travail au démarrage. Le débit maximal est plus bas : pour des centaines de personnes en même temps, gardez les réglages par défaut (voir [Performances](Performances)).
- **5 connexions** à la base au lieu de 20.
- **MySQL** : petits caches, pas de statistiques internes, pas de journal binaire.

## Avec PluginEngine

Le support des [plugins serveur](Plugins-serveur) ajoute environ 90 Mo : mettez `REST_SMALL_MEMORY=384m`. Sur une petite machine, laissez-le de côté si vous n'utilisez pas de plugins : il n'est pas installé par défaut.
