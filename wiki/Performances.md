# Performances

Un serveur ThermoBox n'a pas besoin d'une grosse machine. Sur une base de 4 millions de mesures
(960 boîtiers), avec les réglages par défaut (`rest` 1 Go, `mysql` 1,5 Go) :

| Test de charge | Résultat |
|---|---|
| 150 utilisateurs, 2 s de lecture par page | 155 requêtes/s, 41 ms (p95), 150 Mo de mémoire Java |
| 400 utilisateurs, 2 s de lecture par page | 20 ms (p95), ~3 cœurs, 500 Mo de mémoire Java |
| Sans pause : débit maximal | 770 requêtes/s, sans erreur |

## Mémoire (Docker)

Par défaut, `rest` a 1 Go (Java : 768 Mo au plus) et `mysql` 1,5 Go, dont 512 Mo de cache pour les
données (`innodb_buffer_pool_size`). Tout se change dans `.env` : `REST_MEMORY`, `REST_JAVA_OPTS`,
`MYSQL_MEMORY`, `MYSQL_BUFFER_POOL`, `MYSQL_PERFORMANCE_SCHEMA`, `THERMOBOX_DB_POOL_SIZE`.

- Un petit site (quelques dizaines de boîtiers) tourne avec environ 250 Mo en tout : [Petites machines](Petites-machines).
- Un gros historique : donnez plutôt plus de cache à MySQL (`MYSQL_BUFFER_POOL=1G`, avec `MYSQL_MEMORY`
  au-dessus).

## Accès à la base

`THERMOBOX_DB_ACCESS=jdbc` (défaut) répond à 22 fois plus de requêtes que `jpa` (EclipseLink) sur le
même test. JPA reste disponible pour revenir en arrière en cas de problème ; son retrait sera annoncé
dans les notes de version.

## Mesurer son serveur

```bash
k6 run -e USERS=100 loadtest/thermobox.js
```

La méthode et les chiffres de chaque étape : [loadtest/README.md](https://github.com/IbraxTheKing/ThermoBox/blob/dev/loadtest/README.md).
