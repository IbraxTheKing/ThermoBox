# Mises à jour

Le serveur cherche chaque jour une nouvelle version sur GitHub (et à la demande, client :
**Serveur → Mises à jour**). Les ADMIN sont prévenus dans le client.

## Types de mise à jour

| Type | Exemple depuis 26.10.1 | Ce que cela implique |
|---|---|---|
| Corrective | 26.10.2 | Corrections de bugs et de sécurité, sans nouvelle fonctionnalité ni changement de la base : installation recommandée, sauvegarde facultative |
| Fonctionnelle | 26.11.0 | Nouvelle série : peut modifier la base. Avertissement à accepter, sauvegarde de la base faite d'office, retour arrière non garanti |

## Canaux

- **stable** (défaut) : les versions stables seulement.
- **prerelease** (`THERMOBOX_UPDATE_CHANNEL=prerelease`) : aussi les nightly, bêtas et RC.
- **LTS** (`27.1.0-lts`, prise en charge jusqu'à fin janvier 2028 ; `26.10.8-lts`…) : versions à support long, sans nouvelles fonctionnalités. Elles sont
  séparées du reste dans le client ; un serveur en LTS ne passe qu'à une **LTS plus récente**, les
  autres serveurs peuvent passer à n'importe quelle LTS.

## Installation

Un ADMIN lance l'installation depuis le client. Le serveur :

1. sauvegarde la base (SQL gzip, dans `backups/` du dossier de données) ;
2. télécharge les fichiers et vérifie leur empreinte SHA-256 (publiée par GitHub) ;
3. vérifie la version de Java demandée par la nouvelle version ;
4. garde les fichiers actuels, puis bascule : le serveur s'arrête avec le code 75 et **son lanceur le
   relance** sur la nouvelle version (`docker/rest/entrypoint.sh` dans Docker,
   `scripts/thermobox-rest.sh` ailleurs). Lancé par `java -jar` seul, le serveur refuse d'installer.

Plusieurs serveurs REST qui partagent le dossier de données : une version installée depuis l'un est
appliquée par les autres dans la minute. Chaque étape est affichée pendant l'installation.

Au premier démarrage d'une nouvelle version, ses migrations Flyway mettent la base à jour.

## Retour arrière

Les notes d'une version disent si l'on peut revenir en arrière après l'avoir installée
(`Rétrocompatibilité : oui / non`). Dès qu'une version entre la version visée et celle installée dit
`non`, le client avertit : une version antérieure ne sait pas toujours relire une base migrée, il faut
alors **restaurer la sauvegarde** faite avant la mise à jour (voir
[Sauvegardes et restauration](Sauvegardes-et-restauration)).

Les opérations à faire à la main (section `## Migration` des notes) et les versions « incompatibles »
sont mises en avant avant l'installation.
