# Installer le serveur

Un serveur ThermoBox, c'est le serveur REST (`RestServer.jar` et `base.jar`), une base **MySQL 8** ou
**MariaDB**, et, pour de vrais boîtiers, un broker **MQTT**. L'interface est un client à part
([Thermobox-Ng-Client](https://github.com/IbraxTheKing/Thermobox-Ng-Client)), qui se connecte à
l'adresse du serveur.

Pour une installation qui servira vraiment, suivez [Mettre en production](Production) : ce qui suit est fait pour essayer et
développer (HTTP, broker MQTT ouvert à tous).

## Avec Docker

```bash
git clone https://github.com/IbraxTheKing/ThermoBox.git && cd ThermoBox
sh scripts/init-env.sh                        # crée .env avec des secrets aléatoires
docker compose up -d --build                  # MySQL + serveur REST
docker compose --profile mqtt up -d --build   # + broker MQTT pour de vrais boîtiers
```

Le serveur répond sur `http://localhost:8080` (et en [HTTPS](HTTPS) si vous l'activez) (API : `/api/v2`). Les images publiées
(`ghcr.io/ibraxtheking/thermobox:<version>`, amd64 et arm64), la mémoire des conteneurs et le détail
des fichiers sont dans [DOCKER.md](https://github.com/IbraxTheKing/ThermoBox/blob/dev/DOCKER.md).

Sans `openssl` (Windows hors Git Bash/WSL) : copiez `.env.example` en `.env`, remplissez les mots de
passe et `THERMOBOX_JWT_SECRET` (32 caractères au moins).

## Sans Docker

Prérequis :

- **Java 25** (JRE suffit pour faire tourner, JDK pour compiler). Un serveur encore en Java 23 refuse
  d'installer une version construite pour Java 25 depuis l'interface, et le dit avant : passez d'abord
  sa machine en Java 25.
- **MySQL 8** ou **MariaDB**, une base vide et un compte qui peut y créer des tables (les migrations
  Flyway créent le schéma au premier démarrage).

1. Téléchargez `RestServer.jar` et `base.jar` d'une
   [version publiée](https://github.com/IbraxTheKing/ThermoBox/releases), dans un même dossier
   (`/opt/thermobox/deploy`). Ou compilez-les : `mvn -Pdeploy -DskipTests package` (dossier `deploy/`).
2. Donnez au moins la base et la clé des jetons (voir [Configuration](Configuration)) :
   ```bash
   export THERMOBOX_DB_URL='jdbc:mysql://localhost:3306/thermobox'
   export THERMOBOX_DB_USER='thermobox'
   export THERMOBOX_DB_PASSWORD='…'
   export THERMOBOX_JWT_SECRET='au moins 32 caractères aléatoires'
   ```
3. Lancez le serveur avec **`scripts/thermobox-rest.sh`**, pas avec `java -jar` seul : il relance le
   serveur quand une mise à jour installée depuis l'interface l'arrête (code 75). Avec `java -jar`
   seul, l'installation des mises à jour est refusée, puisque personne ne relancerait le serveur.
   ```bash
   scripts/thermobox-rest.sh /opt/thermobox/deploy
   ```

En service systemd :

```ini
[Service]
User=thermobox
EnvironmentFile=/etc/thermobox.env
ExecStart=/opt/thermobox/scripts/thermobox-rest.sh /opt/thermobox/deploy
Restart=on-failure
```

## Premier démarrage

- Le schéma de la base est créé, puis tenu à jour à chaque version, par les migrations Flyway
  (`THERMOBOX_DB_MIGRATE=false` le laisse à l'administrateur).
- S'il n'y a aucun utilisateur, un compte **ADMIN** est créé ; son mot de passe provisoire est dans
  `<dossier de données>/first-admin-password.txt`. Voir [Premier compte et utilisateurs](Premier-compte-et-utilisateurs).
- Sans configuration MQTT, les boîtiers sont **simulés** (`THERMOBOX_DRIVER=simulated`) : pratique pour
  essayer, à changer pour de vrais boîtiers ([Boîtiers MQTT](Boitiers-MQTT)).
- Installez ensuite un client (Thermobox-Ng-Client) et connectez-le à l'adresse du serveur.

Une valeur de configuration invalide (`THERMOBOX_DRIVER=modbus`, une URL MQTT mal formée) arrête le
démarrage avec un message clair plutôt que de repartir sur une valeur par défaut.
