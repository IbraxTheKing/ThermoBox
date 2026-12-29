# Architecture

Le serveur est un ensemble de modules Maven, en **Kotlin** (JVM 25). Chaque module a son README, qui
détaille ses dossiers et ses fichiers.

| Module | Rôle | README |
|---|---|---|
| `ibr-utils` | Briques génériques : contrat CRUD, service JPA générique, annotations de sécurité REST, exceptions | [ibr-utils](https://github.com/IbraxTheKing/ThermoBox/blob/dev/ibr-utils/README.md) |
| `Common` | Le modèle : entités (hiérarchie, températures, utilisateurs, accès…), interfaces des services, types des mises à jour | [Common](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Common/README.md) |
| `Persistence` | La base : services de stockage en JDBC ou en JPA, migrations Flyway, sauvegarde SQL | [Persistence](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Persistence/README.md) |
| `Business` | Les règles et calculs : hiérarchie, consignes héritées, accès, limites, pilotes des boîtiers (MQTT, simulation), sécurité, alertes, mises à jour | [Business](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Business/README.md) |
| `RestServer` | Le programme lancé : API REST (Jersey + Jetty) sécurisée par JWT, logo, nom et sources du serveur | [RestServer](https://github.com/IbraxTheKing/ThermoBox/blob/dev/RestServer/README.md) |
| `Base` | Pas de code : fabrique `base.jar` (les modules du projet) pour le déploiement | [Base](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Base/README.md) |

Chaque module ne dépend que de ceux à sa gauche :

```
ibr-utils  ←  Common  ←  Persistence  ←  Business  ←  RestServer
```

## Le chemin d'une requête

```
client ──HTTP──▶ RestServer
                  filtres : ancienne API → CORS → jeton JWT et rôle → journal (Audited)
                  ressource (resources/*Resource.kt) ─ DTO (dto/)
                     │
                     ▼ BusinessFactory
                  Business : règles, accès, calculs, cache de la hiérarchie
                     │
                     ▼ PersistenceFactory
                  Persistence : SQL (JDBC, défaut) ou JPA ──▶ MySQL / MariaDB
```

Les mesures suivent un autre chemin : le pilote de boîtiers (`Business/io`) les reçoit (MQTT ou
simulation) et les enregistre directement par les services métier. Les alertes tournent dans leur
propre fil, toutes les 30 s.

## Principes

- **Les règles sont dans `Business`**, jamais dans une ressource REST : une ressource lit la requête,
  appelle un service et rend un DTO. Les droits d'accès aux éléments sont vérifiés dans `Business`
  (`AccessService`), à chaque requête.
- **Les interfaces sont dans `Common`**, les implémentations dans `Persistence` et `Business` : les
  fabriques (`PersistenceFactory`, `BusinessFactory`) choisissent l'implémentation, et les tests
  passent des doublures.
- **Tout est configuré par l'environnement** (`THERMOBOX_*`), lu au démarrage et vérifié : une valeur
  invalide arrête le démarrage.
- **Le dossier de données** garde ce que l'ADMIN règle hors de la base (logo, nom, sources, mises à
  jour…), écrit de façon atomique (fichier à côté, puis déplacé).
- **Code, base et API en anglais** depuis 26.12 (salle → `Room`, consigne → `Setpoint`…) ; les
  messages destinés aux utilisateurs restent en français dans les clients.

## Dossiers du dépôt

```
ThermoBox/
├── ibr-utils/ Common/ Persistence/ Business/ RestServer/ Base/   les modules
├── pom.xml                Maven parent : modules, versions, profil deploy
├── deploy/                (créé par mvn -Pdeploy) RestServer.jar, base.jar, JsfClient.war
├── docker/                Dockerfile du serveur et lanceur (rest/), broker MQTT (mosquitto/)
├── docker-compose.yml     MySQL + REST (+ Mosquitto)
├── loadtest/              test de charge k6
├── scripts/               init-env.sh, thermobox-rest.sh (lanceur), provenance.sh (notes de version)
├── wiki/                  ce wiki, publié sur l'onglet Wiki de GitHub
└── .github/workflows/     ci, nightly, prerelease, release, docker-image, wiki, qodana, summary
```
