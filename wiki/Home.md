# Wiki de ThermoBox Server

ThermoBox supervise les températures de bâtiments, d'étages et de salles (bureaux, salles serveurs,
maison) : mesures des boîtiers en temps réel, consignes, alertes, historique. Ce dépôt est le
**serveur** : une API REST en Kotlin, sa base de données et le lien avec les boîtiers. Les interfaces
sont des clients à part, qui passent par cette API :
[Thermobox-Ng-Client](https://github.com/IbraxTheKing/Thermobox-Ng-Client) (web, PWA, iOS, Android,
Windows, macOS, Linux) et [Thermobox-Client](https://github.com/IbraxTheKing/Thermobox-Client)
(applications natives).

Le wiki a deux parties.

## Administrer un serveur

Pour qui installe, configure et fait tourner un serveur ThermoBox.

| Page | Contenu |
|---|---|
| [Installer le serveur](Installer-le-serveur) | Docker ou Java seul, prérequis, premier démarrage |
| [Mettre en production](Production) | HTTPS obligatoire, MQTT sécurisé, secrets, reverse proxy, sauvegardes, journaux |
| [Configuration](Configuration) | Toutes les variables d'environnement, le dossier de données |
| [Premier compte et utilisateurs](Premier-compte-et-utilisateurs) | Premier ADMIN, import d'utilisateurs, mots de passe provisoires |
| [Accès et groupes](Acces-et-groupes) | Qui voit quels bâtiments, étages et salles |
| [Alertes](Alertes) | Emails et webhooks quand une salle reste trop chaude |
| [Plugins serveur](Plugins-serveur) | Installer, approuver et régler les plugins du serveur |
| [Boîtiers MQTT](Boitiers-MQTT) | Vrais boîtiers, broker, simulation |
| [Mises à jour](Mises-a-jour) | Canaux, LTS, installation depuis l'interface, retour arrière |
| [Sauvegardes et restauration](Sauvegardes-et-restauration) | Sauvegardes de la base, restaurer |
| [Sources et licence (AGPL)](Sources-et-licence) | Ce que l'AGPL demande, déclarer son fork |
| [Performances](Performances) | Mémoire, processeur, test de charge |
| [Dépannage](Depannage) | Les problèmes courants et leur solution |

## Développer et contribuer

Pour qui lit, modifie ou contribue au code.

| Page | Contenu |
|---|---|
| [Architecture](Architecture) | Les modules, les couches, le chemin d'une requête |
| [Compiler et tester](Compiler-et-tester) | Maven, JDK 25, tests et leur base, CI |
| [API REST](API-REST) | Vue d'ensemble de `/api/v2`, sécurité, ancienne API |
| [Écrire un plugin serveur](Ecrire-un-plugin-serveur) | plugin.json, l'API `thermobox`, ses limites |
| [Base de données](Base-de-donnees) | Migrations Flyway, JDBC ou JPA, règles du schéma |
| [Branches et versions](Branches-et-versions) | `dev/`, `feature/`, `hotfix/`… ; numérotation `AA.M.PATCH` |
| [Publier une version](Publier-une-version) | Nightly, bêta, RC, stable : workflows et notes de version |
| [Contribuer](Contribuer) | Les règles à respecter pour qu'une contribution soit acceptée |

Chaque module Maven garde aussi son README, au plus près du code :
[ibr-utils](https://github.com/IbraxTheKing/ThermoBox/blob/dev/ibr-utils/README.md), [Common](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Common/README.md),
[Persistence](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Persistence/README.md), [Business](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Business/README.md),
[RestServer](https://github.com/IbraxTheKing/ThermoBox/blob/dev/RestServer/README.md), [Base](https://github.com/IbraxTheKing/ThermoBox/blob/dev/Base/README.md).

> Ce wiki est écrit dans le dossier [`wiki/`](https://github.com/IbraxTheKing/ThermoBox/tree/dev/wiki) du dépôt : il se modifie par pull request,
> comme le code, et il est publié ici à chaque fusion dans `dev`.
