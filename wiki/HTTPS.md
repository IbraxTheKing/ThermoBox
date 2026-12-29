# HTTPS

Le serveur répond en **HTTP** (port 8080) et, si vous l'activez, **aussi en HTTPS** (port 8443). Les deux marchent en même temps et rien n'est redirigé : un ancien client continue en HTTP.

Sans HTTPS, les mots de passe et les jetons circulent en clair : n'exposez pas un serveur HTTP sur Internet.

## L'activer

Dans un client : **Serveur › Réglages › HTTPS** (administrateurs). C'est immédiat, sans redémarrage, et gardé pour les démarrages suivants. La page montre l'**empreinte** du certificat (SHA-256) et sa date de fin.

Ou sur la machine : `THERMOBOX_HTTPS=true` (ou `false` pour l'interdire). Le réglage n'est alors plus modifiable depuis un client.

Si HTTPS ne peut pas démarrer (port pris, certificat illisible), le serveur continue en HTTP et la page dit pourquoi.

## Le certificat

**Par défaut, le serveur crée le sien** (valable 825 jours, refait 30 jours avant la fin). Aucune autorité ne le garantit :

- les applications ThermoBox montrent son empreinte à la première connexion. Comparez-la avec celle de la page HTTPS, acceptez : elle est retenue, et un certificat différent sera signalé ;
- un navigateur affiche un avertissement, à accepter une fois en ouvrant `https://adresse:8443/api/v2/server`.

`THERMOBOX_TLS_HOSTNAMES=thermobox.lan,192.168.1.20` ajoute des noms à ce certificat.

**Avec le vôtre** (Let's Encrypt, autorité de l'entreprise), il n'y a rien à accepter :

```bash
THERMOBOX_TLS_CERT=/etc/letsencrypt/live/thermobox.exemple.fr/fullchain.pem
THERMOBOX_TLS_KEY=/etc/letsencrypt/live/thermobox.exemple.fr/privkey.pem
```

La clé ne doit pas avoir de mot de passe. Un certificat renouvelé est relu dans l'heure, sans redémarrage. Avec Docker, montez les fichiers dans un volume et donnez leurs chemins dans le conteneur (`TLS_CERT` et `TLS_KEY` du fichier `.env`).

Une application web servie en HTTPS ne peut appeler le serveur qu'en HTTPS : c'est une règle des navigateurs.

## Derrière un reverse proxy

Si nginx, Caddy ou Traefik s'occupe déjà de HTTPS, laissez celui du serveur éteint : le proxy lui parle en HTTP.
