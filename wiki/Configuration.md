# Configuration

Toute la configuration passe par des **variables d'environnement** : aucun secret ni réglage propre à
une installation n'est dans le code ou les fichiers du projet. Avec Docker, elles viennent de `.env`
(voir `.env.example`). Le reste se règle depuis un client, par un ADMIN (nom et logo du serveur,
mode Pro, limites de température, alertes, sources du fork…).

## Variables

| Variable | Défaut | Rôle |
|---|---|---|
| `THERMOBOX_DB_URL` | `jdbc:mysql://localhost:3306/thermobox` | Base MySQL ou MariaDB |
| `THERMOBOX_DB_USER` / `THERMOBOX_DB_PASSWORD` | *obligatoires* | Identifiants de la base |
| `THERMOBOX_DB_MIGRATE` | `true` | `false` : pas de migration du schéma au démarrage |
| `THERMOBOX_DB_POOL_SIZE` | `20` | Connexions à la base au plus en même temps ; les autres requêtes attendent leur tour |
| `THERMOBOX_DB_ACCESS` | `jdbc` | `jdbc` (SQL direct, défaut depuis 26.12) ou `jpa` (EclipseLink, l'accès de 26.11) |
| `THERMOBOX_JWT_SECRET` | *obligatoire* | Clé de signature des jetons, 32 caractères au moins |
| `THERMOBOX_JWT_TTL_MINUTES` | `60` | Durée de vie d'un jeton |
| `THERMOBOX_DRIVER` | `simulated` | `simulated` (boîtiers simulés) ou `mqtt` (vrais boîtiers) |
| `THERMOBOX_MQTT_URL` | `tcp://localhost:1883` | Broker MQTT (`ssl://hôte:8883` pour TLS) |
| `THERMOBOX_MQTT_USER` / `THERMOBOX_MQTT_PASSWORD` | *aucun* | Identifiants du broker, s'il en demande |
| `THERMOBOX_HTTP_HOST` / `THERMOBOX_HTTP_PORT` | `localhost` / `8080` | Écoute du serveur REST (`0.0.0.0` pour le réseau) |
| `THERMOBOX_DISCOVERY` | `true` (`false` dans l'image Docker) | Le serveur s'annonce sur le réseau local, voir [Trouver le serveur](Trouver-le-serveur) |
| `THERMOBOX_HTTPS` | vide | HTTPS en plus de HTTP. Vide : un administrateur l'active depuis un client. `true` ou `false` : décidé ici. Voir [HTTPS](HTTPS) |
| `THERMOBOX_HTTPS_PORT` / `THERMOBOX_HTTPS_PUBLIC_PORT` | `8443` / le même | Port écouté, et port vu par les clients si un conteneur en publie un autre |
| `THERMOBOX_TLS_CERT` + `THERMOBOX_TLS_KEY` | | Votre certificat et sa clé (PEM) |
| `THERMOBOX_TLS_KEYSTORE` + `THERMOBOX_TLS_KEYSTORE_PASSWORD` | | Ou un fichier PKCS#12 (`.p12`, `.pfx`) |
| `THERMOBOX_TLS_HOSTNAMES` | | Noms et adresses ajoutés au certificat créé par le serveur |
| `THERMOBOX_DATA_DIR` | `~/.thermobox` | Dossier de données (ci-dessous) |
| `THERMOBOX_UPDATE_CHANNEL` | `stable` | `stable` ou `prerelease` (nightly, bêta, RC aussi), voir [Mises à jour](Mises-a-jour) |
| `THERMOBOX_UPDATE_CHECK` | `true` | `false` coupe la recherche quotidienne de mises à jour |
| `THERMOBOX_UPDATE_REPO` | `IbraxTheKing/ThermoBox` | Dépôt GitHub d'où viennent les mises à jour (un fork qui publie les siennes) |
| `THERMOBOX_GITHUB_TOKEN` | *aucun* | Jeton GitHub, seulement si l'API GitHub limite le serveur |
| `THERMOBOX_ADMIN_USERNAME` / `THERMOBOX_ADMIN_PASSWORD` | `admin` / *tiré au hasard* | Premier compte, créé seulement si la base n'a aucun utilisateur |
| `THERMOBOX_PROVISIONAL_PASSWORD_DAYS` | `7` | Validité des mots de passe provisoires (1 à 90 jours) |
| `THERMOBOX_IMPORT_SOURCES` | `<données>/import-sources.json` | Bases de données d'où importer des utilisateurs |
| `THERMOBOX_ALERTS` | `true` | `false` : ce serveur ne surveille pas les salles et n'envoie pas d'alertes |
| `THERMOBOX_ALERTS_ALLOW_PRIVATE_NETWORKS` | `false` | `true` : les webhooks peuvent viser le réseau local (et HTTP) |
| `THERMOBOX_SECRETS_KEY` | `<données>/secrets.key` | Clé des secrets des canaux d'alerte (32 octets en Base64) |
| `THERMOBOX_SOURCE_URL` | *le dépôt du build* | Adresse des sources de ce serveur, s'il fait tourner un fork (voir [Sources et licence](Sources-et-licence)) |

Avec Docker, `.env` règle aussi la mémoire : `REST_MEMORY`, `REST_JAVA_OPTS`, `MYSQL_MEMORY`,
`MYSQL_BUFFER_POOL`, `MYSQL_PERFORMANCE_SCHEMA` (voir [Performances](Performances)).

## Dossier de données (`THERMOBOX_DATA_DIR`)

Ce que le serveur écrit hors de la base : `~/.thermobox`, ou le volume `thermobox_data` sous Docker.
Plusieurs serveurs REST peuvent le partager.

```
interface.properties             mode d'affichage choisi par un ADMIN (glass = Maison, panel = Pro)
temperature-limits.properties    limites des mesures et des consignes
branding/logo.png | logo.svg     logo donné par un ADMIN
branding/name.txt                nom du serveur donné par un ADMIN
branding/source.properties       adresse des sources d'un fork (AGPL), donnée par un ADMIN
updates/<version>/               RestServer.jar, base.jar d'une version téléchargée ou gardée
updates/current                  version à lancer (lue par les lanceurs)
updates/installation.json        dernière installation et ses étapes
backups/                         sauvegardes de la base faites avant une mise à jour
secrets.key                      clé des secrets des alertes (mots de passe SMTP, URL de webhooks)
first-admin-password.txt         mot de passe provisoire du premier compte (effacé une fois changé)
import-sources.json              bases d'où importer des utilisateurs
jdbc-drivers/                    pilotes JDBC en plus, pour importer d'une autre base
```

Sauvegardez ce dossier avec la base : `secrets.key` surtout, sans laquelle les secrets des alertes
sont à saisir de nouveau.
