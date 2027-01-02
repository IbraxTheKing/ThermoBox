# ThermoBox avec Docker

> **En production**, utilisez `docker-compose.prod.yml` (HTTPS obligatoire, broker avec comptes, secrets en fichiers, sauvegardes) :
> `sh scripts/init-production.sh` puis `docker compose up -d`, voir [Mettre en production](wiki/Production.md).
> `docker-compose.yml`, décrit ici, sert à développer et à essayer : HTTP, et un broker MQTT ouvert à tous.

## Démarrage rapide

```bash
sh scripts/init-env.sh                              # crée .env avec des secrets aléatoires
docker compose up -d --build                        # MySQL + REST + broker MQTT (cette machine seulement)
```

Sans `openssl` (Windows hors Git Bash/WSL) : copiez `.env.example` en `.env` et remplissez les mots de passe
et `THERMOBOX_JWT_SECRET` (32 caractères minimum). Ajoutez aussi `.env` au `.gitignore`.

| Service | Profil | URL / port |
|---|---|---|
| REST | toujours | http://localhost:8080 (et https://localhost:8443 une fois HTTPS activé, voir le wiki) |
| MySQL | toujours | 127.0.0.1:3306 (machine locale uniquement) |
| Mosquitto (MQTT), **non sécurisé** | `mqtt` | localhost:1883 |

Les ports se changent dans `.env`.

L'interface est le client Angular [Thermobox-Ng-Client](https://github.com/IbraxTheKing/Thermobox-Ng-Client)
(26.12.0 ou plus récent), déployé à part avec `http://localhost:8080` comme API. L'interface JSF et
ses profils `tomcat` et `wildfly` ont été supprimés en 26.12 : après la mise à jour, arrêtez les anciens
conteneurs avec `docker compose --profile tomcat --profile wildfly down --remove-orphans`.

## Fichiers

```
docker-compose.yml               développement (profil mqtt)
docker-compose.prod.yml          production
compose.proxy.yml                production, derrière un reverse proxy
compose.small.yml                développement, petite machine
.env.example                     modèle de configuration
.dockerignore
scripts/init-env.sh              génère .env (développement)
scripts/init-production.sh       génère .env et secrets/ (production)
scripts/mqtt-account.sh          comptes des boîtiers sur le broker de production
scripts/restore.sh               restaure une sauvegarde, ou l'essaie
docker/rest/Dockerfile           REST : build Maven, puis RestServer.jar + base.jar sur Temurin 25
docker/rest/entrypoint.sh        lance le serveur et le relance après une mise à jour (code 75)
docker/rest/healthcheck.sh       santé du conteneur, en HTTPS quand il est obligatoire
docker/backup/backup.sh          sauvegardes périodiques (production)
docker/mosquitto/                mosquitto.conf (développement), mosquitto.prod.conf et acl (production)
```

## Points à connaître

- **Java 25.** Le bytecode du projet est en Java 25 (LTS) : l'image d'exécution est basée sur Temurin 25.
  `ARG JAVA_VERSION` permet de changer la version.
- **Pas de datasource.** `PersistenceFactory` ouvre ses connexions avec `THERMOBOX_DB_URL/USER/PASSWORD`,
  en JDBC direct par défaut (`THERMOBOX_DB_ACCESS=jpa` pour revenir à EclipseLink, voir
  [Persistence](Persistence/README.md#jpa-ou-jdbc-thermobox_db_access)).
- **MQTT.** `THERMOBOX_DRIVER=simulated` est le mode de test (`sh scripts/init-env.sh --test`) : des boîtiers et des
  températures inventés. Avec `mqtt` (défaut depuis la 27.1.1), le serveur se connecte à
  `THERMOBOX_MQTT_URL` (le service `mosquitto` du profil `mqtt`, ou votre broker).
- **Schéma.** Créé et mis à jour au démarrage par les migrations Flyway (voir
  [Persistence](Persistence/README.md#migration-et-resourcesdbmigration--le-schéma)) : rien à faire à la
  main, même sur une base existante.

## Mémoire et processeur

Par défaut, `rest` a 1 Go (Java : 768 Mo au plus) et `mysql` 1,5 Go, dont 512 Mo de cache pour les
données (`innodb_buffer_pool_size`, 128 Mo seulement sans réglage, ce qui oblige MySQL à relire le disque
dès que l'historique grossit). Les statistiques internes de MySQL (`performance_schema`, ~200 Mo) sont
coupées. Tout se change dans `.env` : `REST_MEMORY`, `REST_JAVA_OPTS`, `MYSQL_MEMORY`,
`MYSQL_BUFFER_POOL`, `MYSQL_PERFORMANCE_SCHEMA`, `THERMOBOX_DB_POOL_SIZE`. Un petit site (quelques
dizaines de boîtiers) tourne avec environ 250 Mo en tout, avec `compose.small.yml`
([mesures](wiki/Petites-machines.md)) ; pour un gros historique, donnez plutôt plus de cache à
MySQL (`MYSQL_BUFFER_POOL=1G`, avec `MYSQL_MEMORY` au-dessus). `loadtest/` mesure l'effet d'un réglage.

Avec ces valeurs par défaut, 400 utilisateurs qui changent de page toutes les 2 s, sur une base de 4
millions de mesures, sont servis en moins de 20 ms (95 % des requêtes) ; le serveur utilise alors au
plus 3 cœurs et 500 Mo de mémoire Java (résultats détaillés dans [loadtest](loadtest/README.md#résultats-de-référence)).

## Image publiée

Chaque version publie l'image du serveur REST sur le registre de GitHub (amd64 et arm64, donc aussi
Raspberry Pi 4/5) : pas besoin de Maven ni des sources pour l'installer.

| Image | Contenu |
|---|---|
| `ghcr.io/ibraxtheking/thermobox:27.1.1-lts` | une version précise (recommandé en production) |
| `ghcr.io/ibraxtheking/thermobox:lts` | la dernière LTS publiée |
| `ghcr.io/ibraxtheking/thermobox:latest` | la dernière version stable (hors LTS) |
| `ghcr.io/ibraxtheking/thermobox:beta`, `:rc`, `:nightly`, `:alpha` | la dernière prépublication de ce type |

Avec ce dépôt (pour `docker-compose.yml` et `.env`), dans `.env` :

```bash
THERMOBOX_IMAGE=ghcr.io/ibraxtheking/thermobox:27.1.1-lts
```

puis `docker compose pull rest && docker compose up -d` (sans `--build`). Pour changer de version :
modifier le numéro, puis les mêmes commandes. Sans `THERMOBOX_IMAGE`, l'image est construite ici
comme avant.

**Image et mises à jour depuis l'interface.** Au démarrage, une image dont la version a changé depuis le
démarrage précédent (`docker compose pull` d'une autre version) passe avant la version installée depuis
l'interface : quelqu'un a changé d'image exprès. Le conteneur l'écrit dans son journal et oublie
`updates/current` (les fichiers de cette version restent dans `updates/`). Une image construite ici
sans numéro (`THERMOBOX_VERSION=dev`) ne le fait jamais. Avec une image publiée, on peut aussi ne mettre
à jour qu'en changeant d'image, et couper la vérification quotidienne (`THERMOBOX_UPDATE_CHECK=false`).

Le paquet est créé au premier passage du workflow `docker-image.yml` ; pour l'ouvrir à tous, passez-le
en public (GitHub → profil → Packages → `thermobox` → Package settings → Change visibility).

## Mises à jour depuis l'interface

Les versions installées depuis **Administration → Mises à jour** (ou `POST /api/v2/updates/{version}/install`)
sont téléchargées dans le volume `thermobox_data` (`/var/lib/thermobox`), avec les sauvegardes de la base
(`backups/`) et les réglages des administrateurs (logo, limites de température, style). Au démarrage, le
conteneur prend la version de `updates/current` si elle existe, sinon les fichiers de l'image : une version
installée survit donc à la recréation du conteneur.

- `THERMOBOX_VERSION` (dans `.env`) inscrit la version dans l'image construite ici. Laissée à `dev`,
  le serveur ne connaît pas sa version et traite toute mise à jour comme fonctionnelle.
- Reconstruire l'image ne remplace pas une version installée depuis l'interface. Pour revenir aux
  fichiers de l'image : `docker compose exec rest rm /var/lib/thermobox/updates/current`, puis
  `docker compose up -d --force-recreate rest`.

## Commandes utiles

```bash
docker compose ps
docker compose logs -f rest
docker compose --profile mqtt down       # arrêt
docker compose --profile mqtt down -v    # arrêt + suppression des données
```

## Dépannage

- `required variable ... is missing` : `.env` absent ou incomplet, lancez `scripts/init-env.sh`.
- Le REST s'arrête avec `THERMOBOX_JWT_SECRET must be at least 32 bytes long` : secret trop court.
- Le REST démarre mais n'est pas joignable : vérifiez que `Main.kt` contient la lecture de `THERMOBOX_HTTP_HOST`
  (sans elle, Jetty n'écoute que sur le loopback du conteneur).
- Erreur `UnsupportedClassVersionError` : le serveur tourne sur un JDK inférieur à 23.
