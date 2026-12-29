# Boîtiers MQTT

Les boîtiers envoient leurs mesures et reçoivent leurs consignes par un **broker MQTT**. Le serveur
choisit son pilote avec `THERMOBOX_DRIVER` :

| Valeur | Effet |
|---|---|
| `simulated` (défaut) | Boîtiers simulés : des mesures plausibles, pour essayer sans matériel |
| `mqtt` | Vrais boîtiers, par le broker `THERMOBOX_MQTT_URL` |

## Broker

- Docker : `docker compose --profile mqtt up -d` ajoute un Mosquitto (`docker/mosquitto/mosquitto.conf`),
  sur `localhost:1883`.
- Un broker existant : `THERMOBOX_MQTT_URL=tcp://hôte:1883`, ou `ssl://hôte:8883` en TLS, avec
  `THERMOBOX_MQTT_USER` / `THERMOBOX_MQTT_PASSWORD` s'il demande des identifiants.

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
