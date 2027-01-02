# Mettre en production

Ce guide installe un serveur ThermoBox fait pour durer : HTTPS seulement, broker MQTT avec un compte par
boîtier, secrets à part, sauvegardes. Il demande la version **27.1.1** ou plus récente.

`docker-compose.yml`, lui, sert à **développer et essayer** : HTTP, et un broker ouvert à tous. Ne le mettez pas sur
un réseau auquel vous ne faites pas confiance.

## 1. Installer

Il faut Docker (Compose 2.24.4 ou plus récent) et `openssl`.

```bash
git clone https://github.com/IbraxTheKing/ThermoBox.git && cd ThermoBox
sh scripts/init-production.sh --origin https://client.exemple.fr --host thermobox.lan,192.168.1.20
docker compose up -d
docker compose logs rest          # les adresses, l'empreinte du certificat
docker compose exec rest cat /var/lib/thermobox/first-admin-password.txt
```

- `--origin` : l'adresse de votre client web ;
- `--host` : les noms et adresses de cette machine, pour les certificats ;
- `--test` : mode de test, des boîtiers simulés et des températures inventées, pour essayer l'installation. Sans lui, le serveur
  écoute de vrais boîtiers, avec son broker.

Le script crée `.env` (les réglages) et `secrets/` (les mots de passe et les clés). Relancé, il ne remplace rien : il
ajoute ce qui manque et renouvelle le certificat du broker avant sa fin.

**Depuis une installation de développement**, lancez le même script : la base, le dossier de données, les mots de passe
et les réglages sont gardés, l'ancien `.env` devient `.env.before-production`. Ce qui change :

- l'adresse : `https://…:8443` au lieu de `http://…:8080`, à corriger dans les clients ;
- les boîtiers : il leur faut un compte et TLS ([Boîtiers MQTT](Boitiers-MQTT)) ;
- les inscriptions : fermées, un administrateur crée les comptes.

## 2. HTTPS

`THERMOBOX_HTTPS_REQUIRED=true` est déjà réglé : pas de port HTTP, et un serveur qui **refuse de démarrer** si HTTPS ne peut
pas marcher. Par défaut il crée son certificat ; pour le vôtre (Let's Encrypt…), copiez-le dans `secrets/tls/` :

```bash
TLS_CERT=/run/tls/fullchain.pem
TLS_KEY=/run/tls/privkey.pem
```

Les fichiers doivent être lisibles par le conteneur (`chmod 644`) : c'est le dossier `secrets/`, fermé aux autres
comptes de la machine, qui les protège. Détails : [HTTPS](HTTPS).

## 3. MQTT

`docker/mosquitto/mosquitto.prod.conf` : TLS, aucun accès anonyme, et chaque boîtier limité à ses propres topics. Un
compte par boîtier :

```bash
sh scripts/mqtt-account.sh add 42
```

N'ouvrez pas le port 8883 sur votre box Internet. Détails : [Boîtiers MQTT](Boitiers-MQTT).

## 4. Clients web (CORS)

`THERMOBOX_CORS_ALLOWED_ORIGINS` liste les pages web qui peuvent appeler l'API, séparées par des virgules, sans chemin :
`https://client.exemple.fr`. Les applications ThermoBox (Windows, macOS, Linux, Android, iOS) sont toujours acceptées.

## 5. Inscriptions

| `THERMOBOX_REGISTRATION_MODE` | Qui peut créer un compte |
|---|---|
| `admin` (ce guide) | Un administrateur, depuis son client |
| `invitation` | Qui a une invitation d'un administrateur |
| `public` (défaut du serveur) | Tout le monde ; le compte ne voit aucune salle |
| `disabled` | Personne ne peut s'inscrire ; un administrateur peut toujours créer un compte |

Voir [Premier compte et utilisateurs](Premier-compte-et-utilisateurs).

## 6. Derrière un reverse proxy

Si nginx, Caddy ou Traefik s'occupe déjà de HTTPS sur cette machine, dans `.env` :

```bash
COMPOSE_FILE=docker-compose.prod.yml:compose.proxy.yml
```

Le serveur ne répond alors qu'en HTTP, et seulement à cette machine (`127.0.0.1:8080`). Aucun port interne n'est visible
du réseau.

**Caddy** (certificat automatique) :

```
thermobox.exemple.fr {
    reverse_proxy 127.0.0.1:8080
}
```

**nginx** :

```nginx
server {
    listen 443 ssl;
    server_name thermobox.exemple.fr;
    ssl_certificate     /etc/letsencrypt/live/thermobox.exemple.fr/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/thermobox.exemple.fr/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:8080;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Host $host;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
server {
    listen 80;
    server_name thermobox.exemple.fr;
    return 301 https://$host$request_uri;
}
```

**Traefik** (fournisseur « file ») :

```yaml
http:
  routers:
    thermobox:
      rule: Host(`thermobox.exemple.fr`)
      entryPoints: [websecure]
      tls: { certResolver: letsencrypt }
      service: thermobox
  services:
    thermobox:
      loadBalancer:
        servers: [{ url: "http://127.0.0.1:8080" }]
```

Le serveur ne croit `X-Forwarded-For`, `X-Forwarded-Host` et `Forwarded` **que s'ils viennent d'un proxy de confiance** :
n'importe qui peut écrire ces en-têtes. Ceux de la machine le sont toujours ; les autres se déclarent dans
`THERMOBOX_TRUSTED_PROXIES` (adresses ou réseaux : `192.168.1.5,172.18.0.0/16`). Mettez l'adresse du proxy, pas tout votre
réseau local. Sans cela, le serveur prend le proxy pour un seul et même client : la limite des inscriptions est
partagée par tous, et son journal le signale.

## 7. Secrets

| Fichier de `secrets/` | |
|---|---|
| `mysql_password`, `mysql_root_password` | Base de données |
| `jwt_secret` | Signature des jetons. Le changer déconnecte tout le monde |
| `mqtt_password` | Compte du serveur sur le broker |
| `mqtt/` | Certificat du broker, `ca.crt` à donner aux boîtiers, comptes (hachés) |
| `mqtt-ca/` | Clé de l'autorité MQTT : ne quitte pas cette machine |
| `tls/` | Votre certificat HTTPS, s'il y en a un |

Les conteneurs les reçoivent en fichiers, jamais en variables : ils n'apparaissent ni dans `docker inspect`, ni dans
les journaux. Sans Docker, même principe : toute variable `THERMOBOX_X` peut être donnée par `THERMOBOX_X_FILE`, le chemin
d'un fichier (`THERMOBOX_DB_PASSWORD_FILE=/etc/thermobox/db`, en `chmod 600`).

`.env`, `secrets/` et `backups/` sont exclus de Git. Gardez une copie chiffrée des deux premiers ailleurs :

```bash
tar cz .env secrets | openssl enc -aes-256-cbc -pbkdf2 -salt -out thermobox-secrets.tar.gz.enc
```

## 8. Ce que font les conteneurs

- **Utilisateurs** : le serveur tourne en `10001`, le broker en `1883`, sans aucun privilège et sur un système de fichiers en
  lecture seule. Ils n'écrivent que dans leur volume (`thermobox_data`, `mosquitto_data`), qui doit leur appartenir ;
  Docker s'en charge pour un volume, pas pour un dossier de la machine (`chown -R 10001:10001 dossier`).
- **Réseau** : MySQL n'a aucun port sur la machine et n'a pas accès à l'extérieur.
- **Santé** : `docker compose ps`. Le serveur est « healthy » quand il est prêt **en HTTPS** ; un HTTP qui répondrait
  encore ne compte pas.

| Adresse | Répond 200 quand |
|---|---|
| `/health/live` | le processus tourne |
| `/health/ready` | il peut servir les clients : démarré, base joignable, HTTPS en marche s'il est obligatoire |
| `/health` | tout ce qui est indispensable marche, le broker MQTT compris ; dit quoi, sans détail |

Sinon 503. Ces adresses sont publiques et ne donnent ni version, ni erreur.

## 9. Sauvegardes et restauration

Le conteneur `backup` en fait une chaque jour dans `backups/`, la vérifie, et garde 14 jours. **Testez-la** de temps en temps,
serveur en marche :

```bash
sh scripts/restore.sh --test
```

Copiez `backups/` sur une autre machine. Détails et restauration : [Sauvegardes et restauration](Sauvegardes-et-restauration).

## 10. Journaux et surveillance

`docker compose logs -f`. Chaque conteneur garde 5 fichiers de 10 Mo au plus (`LOG_MAX_SIZE`, `LOG_MAX_FILES`). Hors Docker, c'est
`journald` qui limite (`SystemMaxUse=` dans `/etc/systemd/journald.conf`).

À surveiller :

```bash
docker compose logs rest | grep '\[ThermoBox security\]'
docker compose logs mosquitto | grep -i 'not authorised\|denied\|error'
docker compose logs backup | grep FAILED
```

Le serveur y écrit : HTTPS qui ne démarre pas, certificat expiré ou bientôt, connexions bloquées après trop d'essais,
inscriptions en trop, origines refusées, broker qui refuse le serveur, réglages encore ouverts au démarrage. Chaque
événement y est une fois par minute au plus, sans mot de passe ni jeton. Les changements faits par les utilisateurs (plugins
installés ou supprimés, accès, rôles) sont dans le client : **Serveur → Journal**.

## Vérifier

- [ ] `curl http://adresse:8080` ne répond pas, `https://adresse:8443/health` dit `UP`
- [ ] `docker compose ps` : tout est « healthy »
- [ ] au démarrage, aucune ligne `[ThermoBox security]` dans le journal du serveur
- [ ] le mot de passe du premier compte est changé
- [ ] `sh scripts/restore.sh --test` réussit
- [ ] une copie de `.env`, `secrets/` et `backups/` est ailleurs, chiffrée
