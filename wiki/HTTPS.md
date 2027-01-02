# HTTPS

Le serveur répond en **HTTP** (port 8080) et, si vous l'activez, **aussi en HTTPS** (port 8443). Par défaut, les deux marchent en même temps et rien n'est redirigé : un ancien client continue en HTTP. Depuis la 27.1.1, HTTP peut être coupé et HTTPS rendu obligatoire.

Sans HTTPS, les mots de passe et les jetons circulent en clair : n'exposez pas un serveur HTTP sur Internet.

## L'activer

Dans un client : **Serveur › Réglages › HTTPS** (administrateurs). C'est immédiat, sans redémarrage, et gardé pour les démarrages suivants. La page montre l'**empreinte** du certificat (SHA-256) et sa date de fin.

Ou sur la machine : `THERMOBOX_HTTPS=true` (ou `false` pour l'interdire ; `THERMOBOX_HTTPS_ENABLED` est le même réglage). Le réglage n'est alors plus modifiable depuis un client.

**Sans HTTPS obligatoire**, si HTTPS ne peut pas démarrer (port pris, certificat illisible), le serveur continue **en HTTP** ; la page et le journal disent pourquoi. Pour qu'il s'arrête plutôt que de continuer en clair, rendez HTTPS obligatoire.

## Le rendre obligatoire, couper HTTP

Seulement sur la machine : un client ne peut pas couper l'adresse par laquelle les autres passent.

| Réglage | HTTP | HTTPS | Si HTTPS ne peut pas démarrer |
|---|---|---|---|
| *(rien)* | oui | au choix de l'administrateur | HTTP continue |
| `THERMOBOX_HTTPS=true` | oui | oui | HTTP continue, signalé dans le journal |
| `THERMOBOX_HTTPS_REQUIRED=true` | non | oui | **le serveur ne démarre pas** |
| `THERMOBOX_HTTPS_REQUIRED=true` + `THERMOBOX_HTTP_ENABLED=true` | oui | oui | **le serveur ne démarre pas** |
| `THERMOBOX_HTTP_ENABLED=false` | non | oui | **le serveur ne démarre pas** |

Obligatoire, il est vérifié avant d'ouvrir le moindre port : certificat lisible, pas expiré, clé qui lui correspond, port libre. Sinon le serveur s'arrête (code 1) et dit pourquoi : « the server does not start: HTTPS is required and cannot start on port 8443: … ». Jamais de HTTP à la place.

Au démarrage, le journal liste les adresses réellement ouvertes. Avant de couper HTTP, vérifiez que vos clients ont une adresse en `https://`.

## Le certificat

TLS 1.2 et 1.3 sont acceptés, rien de plus ancien.

**Par défaut, le serveur crée le sien** (valable 825 jours, refait 30 jours avant la fin). Aucune autorité ne le garantit :

- son empreinte SHA-256 est dans le journal au démarrage et dans la page HTTPS du client ;
- les applications ThermoBox montrent son empreinte à la première connexion. Comparez-la avec celle de la page HTTPS, acceptez : elle est retenue, et un certificat différent sera signalé ;
- un navigateur affiche un avertissement, à accepter une fois en ouvrant `https://adresse:8443/api/v2/server`.

`THERMOBOX_TLS_HOSTNAMES=thermobox.lan,192.168.1.20` ajoute des noms à ce certificat.

**Avec le vôtre** (Let's Encrypt, autorité de l'entreprise), il n'y a rien à accepter :

```bash
THERMOBOX_TLS_CERT=/etc/letsencrypt/live/thermobox.exemple.fr/fullchain.pem
THERMOBOX_TLS_KEY=/etc/letsencrypt/live/thermobox.exemple.fr/privkey.pem
```

La clé ne doit pas avoir de mot de passe. Un certificat renouvelé est relu dans l'heure, sans redémarrage ; un nouveau qui serait expiré ou sans la bonne clé est ignoré, l'actuel reste. Le journal prévient 14 jours avant la fin. Avec Docker, montez les fichiers dans un volume et donnez leurs chemins dans le conteneur (`TLS_CERT` et `TLS_KEY` du fichier `.env`).

Une application web servie en HTTPS ne peut appeler le serveur qu'en HTTPS : c'est une règle des navigateurs.

## Derrière un reverse proxy

Si nginx, Caddy ou Traefik s'occupe déjà de HTTPS, laissez celui du serveur éteint : le proxy lui parle en HTTP, sur une adresse que le réseau ne voit pas. Configurations et proxies de confiance : [Mettre en production](Production).
