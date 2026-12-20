# Base de données

**MySQL 8** ou **MariaDB**. Détails : [Persistence/README.md](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Persistence/README.md).

## Migrations Flyway

Le schéma est créé puis tenu à jour au démarrage par les migrations de
`Persistence/src/main/resources/db/migration` (`V1__…sql`, `V2__…sql`…). Ni JDBC ni JPA ne créent ou
ne modifient de table.

Règles :

- **Une migration publiée ne se modifie jamais** (Flyway vérifie leur somme de contrôle) : un
  changement du schéma est une nouvelle migration, au numéro suivant.
- Une migration doit passer sur une base vide **et** sur une base réelle déjà remplie (plusieurs
  millions de mesures) : pensez aux index, et au temps qu'elle prend au premier démarrage.
- Tables et colonnes en anglais, au singulier (`room`, `user_group`) ; `user` est entre backticks.
- Une migration qui change la base d'une façon que les versions précédentes ne suivraient pas
  (renommage, copie, table tenue à jour) rend la version **non rétrocompatible** : dites-le dans les
  notes de version (voir [Publier une version](Publier-une-version)).

## JDBC ou JPA (`THERMOBOX_DB_ACCESS`)

Deux implémentations des mêmes services de stockage, sur les mêmes tables :

- `jdbc` (défaut depuis 26.12) : SQL écrit à la main (`persistence/jdbc`), 22 fois plus rapide sur le
  test de charge ;
- `jpa` : EclipseLink (`persistence/jpa`), gardé pour revenir en arrière ; son retrait sera annoncé.

Un nouveau service de stockage s'écrit en JDBC ; tant que JPA existe, il doit aussi y avoir son
implémentation (ou refuser clairement en JPA). `JdbcDataServicesTest` teste le SQL contre une vraie base
(voir [Compiler et tester](Compiler-et-tester)).

## Données volumineuses

Les mesures brutes (`temperature`) grossissent vite : les courbes longues et l'aperçu lisent les
moyennes horaires (`measurement_hourly`) et la dernière mesure de chaque boîtier
(`latest_measurement`), tenues à jour à chaque mesure.
