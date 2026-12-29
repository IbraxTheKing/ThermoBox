# Alertes de température

Le serveur surveille lui-même les salles, qu'un client soit connecté ou non : quand une salle reste
au-dessus de sa consigne, il prévient les personnes concernées **par email ou par webhook** (Discord,
Slack, Mattermost, Teams, n8n, Home Assistant…), puis quand elle revient à la normale. Tout se règle
depuis un client, par un ADMIN : aucun fichier à modifier sur le serveur. `THERMOBOX_ALERTS=false`
coupe la surveillance sur ce serveur.

## Canaux : où envoyer

- **Email** : serveur SMTP, port, chiffrement (`STARTTLS`, `SSL`, ou `NONE` sur un réseau de
  confiance), identifiant et mot de passe, expéditeur, jusqu'à 50 destinataires.
- **Webhook** : une URL et son format : `DISCORD` (message avec un encadré coloré), `SLACK`
  (`{"text": …}`, compris aussi par Mattermost, Rocket.Chat, Teams) ou `GENERIC` (toute l'alerte en
  JSON). En-tête `Authorization` et signature HMAC (`X-ThermoBox-Signature: sha256=…`) facultatifs.
- Un **texte personnalisé** peut remplacer le message : `{type}`, `{room}`, `{place}`,
  `{temperature}`, `{peak}`, `{setpoint}`, `{threshold}`, `{since}`, `{duration}`, `{devices}`,
  `{rule}`, `{channel}`, `{date}`.
- **Tester** un canal envoie aussitôt un message de test et dit s'il est parti, ou pourquoi il a échoué.

## Règles : quand alerter, et qui

| Réglage | Défaut | Rôle |
|---|---|---|
| Tolérance | 1 °C | Écart au-dessus de la consigne avant qu'une mesure compte (0 à 20 °C) |
| Durée minimale | 10 min | Durée au-dessus avant l'alerte : une mesure qui franchit et revient n'alerte pas (0 à 6 h) |
| Retour à la normale | 10 min | Durée revenue sous le seuil avant la fin de l'alerte (0 à 6 h) |
| Rappel | jamais | Rappel tant que ça dure (5 min à 7 jours) |
| Prévenir du retour | oui | Un message quand la salle revient à la normale |
| Portée | | Toute l'installation, ou des bâtiments, étages, salles (avec ce qu'ils contiennent) |
| Canaux | | Les canaux à prévenir |

- **Une alerte par salle et par règle**, envoyée quand le dépassement a duré, puis aux rappels et à la
  fin, jamais à chaque mesure.
- **Un message par canal** : les alertes dues sur un canal au même moment partent ensemble, une ligne
  par salle (découpées en « (1/2) », « (2/2) » au-delà de ce que le canal accepte).
- **La salle est en dépassement** quand l'un de ses boîtiers mesure plus que consigne + tolérance pendant
  la durée minimale ; elle revient à la normale quand **tous** ses boîtiers sont repassés sous le seuil.
  Un boîtier muet depuis 30 min ne déclenche ni ne clôt rien.
- **Règles qui se chevauchent** : la plus proche de la salle s'applique (salle, puis étage, bâtiment,
  puis règles globales) ; plusieurs règles au même niveau s'appliquent toutes.
- Règle désactivée ou supprimée, salle supprimée, consigne retirée : l'alerte en cours est annulée, sans message.

## Fonctionnement

- Toutes les 30 s, dans un fil à part : un serveur SMTP ou un webhook lent ne retarde jamais la
  réception des mesures. Un redémarrage ne perd rien et n'alerte pas deux fois.
- Plusieurs serveurs REST sur la même base : un verrou MySQL fait qu'un seul surveille et envoie.
- Un échec passager (réseau, erreur 5xx, limite de débit) est réessayé après 1, 5, 15, 60 puis 180 min ;
  un refus définitif (adresse inconnue, erreur 4xx) est marqué en échec tout de suite. 20 messages par
  minute et par canal au plus.
- **Secrets** (mots de passe SMTP, URL des webhooks, en-têtes, clés de signature) : jamais renvoyés par
  l'API, chiffrés (AES-256-GCM) dans la base avec `secrets.key` du dossier de données (ou
  `THERMOBOX_SECRETS_KEY`). Sans cette clé, il faut les saisir de nouveau.
- **Webhooks** : seules les adresses publiques en HTTPS sont acceptées, vérifiées à l'enregistrement et
  avant chaque envoi, sans suivre de redirection. Pour un service interne :
  `THERMOBOX_ALERTS_ALLOW_PRIVATE_NETWORKS=true`. Le serveur SMTP peut être sur le réseau local.
