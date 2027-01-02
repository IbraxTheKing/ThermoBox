# Sauvegardes et restauration

## Ce qu'il faut sauvegarder

- **La base** MySQL / MariaDB : salles, mesures, consignes, utilisateurs, accès, alertes, journal.
- **Le dossier de données** (`THERMOBOX_DATA_DIR`, volume `thermobox_data` sous Docker) : réglages du
  serveur, logo, certificat créé par le serveur, et surtout `secrets.key`, sans laquelle les secrets des alertes sont perdus.
- **Les réglages et les secrets de la machine** : `.env` et `secrets/` ([production](Production)), ou votre fichier d'environnement et
  votre certificat. Gardez-les chiffrés, ailleurs que sur le serveur.

Une sauvegarde contient des secrets et des données personnelles : protégez-la comme le serveur.

## En production : chaque jour, toute seule

Le conteneur `backup` de `docker-compose.prod.yml` en fait une par jour dans `backups/<date>/` (base et dossier de données), la vérifie et
garde 14 jours (`BACKUP_EVERY_HOURS`, `BACKUP_KEEP_DAYS`, `BACKUP_FOLDER`). Une sauvegarde ratée est refaite un quart d'heure plus tard et
se voit dans son journal (`FAILED`) ; les anciennes ne sont effacées qu'après une réussie.

```bash
docker compose exec backup bash /usr/local/bin/backup.sh once     # une maintenant
docker compose exec backup bash /usr/local/bin/backup.sh check    # la dernière est-elle entière ?
```

**Intégrité** : `check` compare les sommes SHA-256, la compression, et la fin du dump (un dump coupé n'a pas sa dernière ligne).

**Une sauvegarde n'est fiable qu'une fois restaurée.** Faites-le chaque mois ; le serveur continue de tourner, la base d'essai est
effacée après :

```bash
sh scripts/restore.sh --test              # la dernière
sh scripts/restore.sh --test <date>
```

Et copiez `backups/` sur une autre machine : au même endroit que le serveur, elle disparaît avec lui.

## Avant une mise à jour

Avant chaque mise à jour fonctionnelle (et avant une corrective, si l'ADMIN le demande), le serveur
écrit une sauvegarde SQL compressée dans `<dossier de données>/backups/`.

Hors de `docker-compose.prod.yml`, planifiez un `mysqldump` :

```bash
mysqldump --single-transaction -u thermobox -p thermobox | gzip > thermobox-$(date +%F).sql.gz
# Docker :
docker compose exec -T mysql sh -c 'mysqldump --single-transaction -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE"' \
  | gzip > thermobox-$(date +%F).sql.gz
```

## Restaurer en production

```bash
sh scripts/restore.sh <date>
```

Le script demande confirmation, puis : il sauvegarde l'état actuel, **arrête** le serveur, remplace la **base**, puis les
**données** (avec leur propriétaire et leurs **permissions**), **redémarre** et attend que le serveur soit prêt.

Sur une machine neuve, avant cela :

1. installez Docker et récupérez le dépôt, à la même version ;
2. remettez `.env` et `secrets/` (`chmod 700 secrets`), et la sauvegarde dans `backups/` ;
3. `docker compose up -d --wait`, puis la commande ci-dessus.

Ensuite, vérifiez : `docker compose ps` (« healthy »), une connexion, une salle et son historique, un message d'essai sur un canal
d'alerte (il prouve que `secrets.key` est la bonne).

## Restaurer à la main

Serveur arrêté, sur une base vide (ou celle à remplacer) :

```bash
gunzip -c backups/<fichier>.sql.gz | mysql -u <utilisateur> -p <base>
```

Puis relancez la version qui correspond à cette sauvegarde (pour un retour arrière : la version d'avant
la mise à jour, gardée dans `updates/<version>/`).
