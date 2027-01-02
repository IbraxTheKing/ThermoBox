# Boîtiers MQTT

Les boîtiers envoient leurs mesures et reçoivent leurs consignes par un **broker MQTT**. Le serveur
choisit son pilote avec `THERMOBOX_DRIVER` :

| Valeur | Effet |
|---|---|
| `mqtt` (défaut depuis la 27.1.1) | Vrais boîtiers, par le broker `THERMOBOX_MQTT_URL` |
| `simulated` | **Mode de test** : des boîtiers simulés, des températures **inventées** |

Le mode de test se demande toujours : `sh scripts/init-env.sh --test` (développement) ou `sh scripts/init-production.sh --test` (essayer une
installation de production), ou la variable seule sans Docker. Le serveur l'annonce au démarrage (« TEST MODE »). Ses mesures
restent dans la base : pour passer à de vrais boîtiers, repartez d'une base vide.

## Broker

- **Production** : `docker-compose.prod.yml` ajoute un Mosquitto en TLS, avec un compte par boîtier (ci-dessous).
- **Développement** : `docker-compose.yml` ajoute un Mosquitto (`docker/mosquitto/mosquitto.conf`),
  sur `localhost:1883` (`MQTT_BIND=0.0.0.0` pour des boîtiers du réseau). **Il n'est pas sécurisé** : sans compte ni chiffrement, n'importe qui sur le réseau peut envoyer de
  fausses températures et changer les consignes. Ne l'utilisez pas pour une vraie installation.
- Un broker existant : `THERMOBOX_MQTT_URL=tcp://hôte:1883`, ou `ssl://hôte:8883` en TLS, avec
  `THERMOBOX_MQTT_USER` / `THERMOBOX_MQTT_PASSWORD` s'il demande des identifiants, et `THERMOBOX_MQTT_CA` (fichier PEM) si son
  certificat vient de votre propre autorité. Le certificat est toujours vérifié, son nom aussi.

## Production : un compte par boîtier

```bash
sh scripts/init-production.sh --host thermobox.lan,192.168.1.20
docker compose up -d
```

Chaque boîtier a un compte du nom de son **identifiant** dans ThermoBox (affiché dans le client) :

```bash
sh scripts/mqtt-account.sh add 42             # donne son mot de passe, une seule fois
sh scripts/mqtt-account.sh remove 42
sh scripts/mqtt-account.sh list
```

Dans le boîtier : l'adresse de la machine, le port **8883**, TLS avec l'autorité `secrets/mqtt/ca.crt`, l'utilisateur `42` et ce mot de
passe. Ce que le broker lui permet (`docker/mosquitto/acl`), et rien d'autre :

| Compte | Peut publier | Peut lire |
|---|---|---|
| `42` (boîtier) | `thermobox/temperatures/42` | `thermobox/setpoints/42`, `thermobox/consignes/42` |
| `thermobox-server` | toutes les consignes | les annonces et toutes les températures |
| `thermobox-enrolment` | `thermobox/rooms`, `thermobox/salles` | rien |

Un boîtier ne peut donc ni envoyer de mesure pour un autre, ni lire ou changer sa consigne, ni se faire passer pour lui.

**Nouveaux boîtiers.** Créez-les dans le client, puis donnez-leur un compte. S'ils doivent s'annoncer eux-mêmes, ouvrez le
temps de l'installation un compte qui ne sait faire que cela : `sh scripts/mqtt-account.sh enrolment`, puis
`remove enrolment`.

**Boîtiers sans TLS.** Le broker de production n'accepte que TLS. Un micrologiciel qui ne le connaît pas est à mettre à jour ;
en attendant, gardez-le sur un réseau séparé avec un broker à part.

## Topics

| Topic | Sens | Contenu |
|---|---|---|
| `thermobox/rooms` | boîtier → serveur | Un boîtier s'annonce : son identifiant (texte) ; le serveur l'enregistre |
| `thermobox/temperatures/<id>` | boîtier → serveur | Une mesure, un nombre en texte (`21.5`) ; l'heure est celle de l'arrivée |
| `thermobox/setpoints/<id>` | serveur → boîtier | La consigne de sa salle |

Les anciens topics (`thermobox/salles` pour s'annoncer, `thermobox/consignes/<id>` pour la consigne)
restent servis pour les boîtiers installés avant 26.11.

Une mesure hors des limites du serveur (client : **Serveur → Réglages → Températures acceptées**) est
prise pour une erreur de capteur et ignorée. Un boîtier qui n'est rattaché à aucune salle est signalé
dans l'aperçu du client, pour qu'un ADMIN le range.

Écrire un pilote pour un autre protocole :
[Business/io/README.md](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Business/src/main/kotlin/ax/ibr/thermobox/business/io/README.md).
