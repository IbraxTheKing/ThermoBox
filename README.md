# ThermoBox Server

ThermoBox supervise les températures de bâtiments, d'étages et de salles, au bureau, dans une salle
serveurs ou à la maison : mesures des boîtiers en temps réel, consignes (héritées d'un bâtiment ou
d'un étage), alertes par email et webhook, historique et statistiques, accès par utilisateur et par
groupe, mises à jour depuis l'interface.

Ce dépôt est le **serveur** : une API REST en Kotlin (JVM 25), sa base MySQL / MariaDB et le lien
avec les boîtiers par MQTT. Les interfaces sont à part et passent par cette API :

## Licence et sources

ThermoBox Server est sous licence **GNU AGPL 3.0** ([LICENSE](LICENSE)) : quiconque utilise un
serveur ThermoBox, même à distance, doit pouvoir obtenir ses sources. Chaque serveur les donne dans
`GET /api/v2/server/source` (sans connexion), et les clients affichent ce lien.

- Par défaut, c'est le dépôt et le commit d'où vient la version installée (les workflows de
  publication les inscrivent dans le build, et dans les notes de chaque version).
- Un serveur qui fait tourner un **fork** doit donner l'adresse de ce fork : un administrateur la
  règle avec `PUT /api/v2/server/source` (`{"url": "https://github.com/vous/ThermoBox", "note": "ce
  que le fork change"}`), ou la variable d'environnement `THERMOBOX_SOURCE_URL`.

## Quick Start
- [Thermobox-Ng-Client](https://github.com/IbraxTheKing/Thermobox-Ng-Client) : web, PWA, iOS,
  Android, Windows, macOS et Linux ;
- [Thermobox-Client](https://github.com/IbraxTheKing/Thermobox-Client) : applications natives
  Windows, macOS et Linux.

## Démarrer

```bash
git clone https://github.com/IbraxTheKing/ThermoBox.git && cd ThermoBox
sh scripts/init-env.sh             # .env avec des secrets aléatoires
docker compose up -d --build       # MySQL + serveur REST sur http://localhost:8080
```

Puis connectez un client à `http://localhost:8080`. Le premier compte ADMIN et son mot de passe
provisoire sont créés au premier démarrage (`first-admin-password.txt` du dossier de données).

Sans Docker, avec Java 25 et MySQL : [Installer le serveur](https://github.com/IbraxTheKing/ThermoBox/wiki/Installer-le-serveur).

## Documentation

Tout est dans le **[wiki](https://github.com/IbraxTheKing/ThermoBox/wiki)** :

- **Administrer** : [installer](https://github.com/IbraxTheKing/ThermoBox/wiki/Installer-le-serveur),
  [configurer](https://github.com/IbraxTheKing/ThermoBox/wiki/Configuration),
  [utilisateurs](https://github.com/IbraxTheKing/ThermoBox/wiki/Premier-compte-et-utilisateurs),
  [accès](https://github.com/IbraxTheKing/ThermoBox/wiki/Acces-et-groupes),
  [alertes](https://github.com/IbraxTheKing/ThermoBox/wiki/Alertes),
  [boîtiers MQTT](https://github.com/IbraxTheKing/ThermoBox/wiki/Boitiers-MQTT),
  [mises à jour](https://github.com/IbraxTheKing/ThermoBox/wiki/Mises-a-jour),
  [sauvegardes](https://github.com/IbraxTheKing/ThermoBox/wiki/Sauvegardes-et-restauration),
  [dépannage](https://github.com/IbraxTheKing/ThermoBox/wiki/Depannage) ;
- **Développer** : [architecture](https://github.com/IbraxTheKing/ThermoBox/wiki/Architecture),
  [compiler et tester](https://github.com/IbraxTheKing/ThermoBox/wiki/Compiler-et-tester),
  [API REST](https://github.com/IbraxTheKing/ThermoBox/wiki/API-REST),
  [base de données](https://github.com/IbraxTheKing/ThermoBox/wiki/Base-de-donnees),
  [branches et versions](https://github.com/IbraxTheKing/ThermoBox/wiki/Branches-et-versions),
  [publier une version](https://github.com/IbraxTheKing/ThermoBox/wiki/Publier-une-version),
  **[contribuer](https://github.com/IbraxTheKing/ThermoBox/wiki/Contribuer)**.

Docker en détail : [DOCKER.md](DOCKER.md). Chaque module a aussi son README, au plus près du code :
[ibr-utils](ibr-utils/README.md), [Common](Common/README.md), [Persistence](Persistence/README.md),
[Business](Business/README.md), [RestServer](RestServer/README.md), [Base](Base/README.md).

## Versions

`AA.M.PATCH` (`26.12.3`, `27.1.0`), une série par mois ; préversions nightly, bêta et RC ; versions à
support long `-lts` (**27.1**, prise en charge jusqu'à fin janvier 2028). Détails : [Branches et versions](https://github.com/IbraxTheKing/ThermoBox/wiki/Branches-et-versions).

## Licence

**GNU AGPL 3.0** ([LICENSE](LICENSE)). Quiconque utilise un serveur ThermoBox, même à distance, peut
obtenir ses sources : chaque serveur donne leur adresse dans `GET /api/v2/server/source`, et un serveur
qui fait tourner un fork doit donner celle de son fork
([Sources et licence](https://github.com/IbraxTheKing/ThermoBox/wiki/Sources-et-licence)).
