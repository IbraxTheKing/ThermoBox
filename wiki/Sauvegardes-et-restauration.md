# Sauvegardes et restauration

## Ce qu'il faut sauvegarder

- **La base** MySQL / MariaDB : salles, mesures, consignes, utilisateurs, accès, alertes, journal.
- **Le dossier de données** (`THERMOBOX_DATA_DIR`, volume `thermobox_data` sous Docker) : réglages du
  serveur, logo, et surtout `secrets.key`, sans laquelle les secrets des alertes sont perdus.

## Sauvegardes automatiques

Avant chaque mise à jour fonctionnelle (et avant une corrective, si l'ADMIN le demande), le serveur
écrit une sauvegarde SQL compressée dans `<dossier de données>/backups/`.

Pour des sauvegardes régulières, le plus simple reste un `mysqldump` planifié :

```bash
mysqldump --single-transaction -u thermobox -p thermobox | gzip > thermobox-$(date +%F).sql.gz
# Docker :
docker compose exec -T mysql sh -c 'mysqldump --single-transaction -u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DATABASE"' \
  | gzip > thermobox-$(date +%F).sql.gz
```

## Restaurer

Serveur arrêté, sur une base vide (ou celle à remplacer) :

```bash
gunzip -c backups/<fichier>.sql.gz | mysql -u <utilisateur> -p <base>
```

Puis relancez la version qui correspond à cette sauvegarde (pour un retour arrière : la version d'avant
la mise à jour, gardée dans `updates/<version>/`).
