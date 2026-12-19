# Plugins serveur

Un plugin serveur ajoute une fonction à ThermoBox **sans toucher à son code** : récupérer la météo et la garder à côté des salles, calculer un indicateur chaque nuit, exposer une petite API pour les clients… Il est écrit en JavaScript et tourne **dans le serveur**, enfermé dans un bac à sable.

> Page pour les administrateurs. Pour écrire un plugin : [Écrire un plugin serveur](Ecrire-un-plugin-serveur).

## Ce qu'un plugin peut faire, et ce qu'il ne peut pas

Un plugin ne fait **que** ce que son `plugin.json` demande et que vous avez approuvé :

| Permission | Ce qu'elle permet |
|---|---|
| `rooms.read` | Lire les bâtiments, étages et salles (noms et liens) |
| `climate.read` | Lire les températures et les consignes |
| `storage` | Garder des données dans **ses propres tables** |
| `network` | Aller sur Internet, **seulement sur les sites listés** |
| `tasks` | Lancer des tâches à intervalle régulier |
| `routes` | Répondre aux clients (`/api/v2/plugin-api/<id>/…`) |
| `client` | Envoyer une partie aux clients qui acceptent les plugins serveur |

Ce qu'aucun plugin ne peut faire, quelles que soient ses permissions :

- **modifier ou supprimer une donnée de ThermoBox** (salles, mesures, consignes, utilisateurs…) : il ne lit que, et seulement ce que sa permission lui ouvre ;
- écrire du SQL : il passe par l'API `thermobox.db`, et le serveur construit chaque requête **uniquement sur ses tables** à lui, nommées `plg_<plugin>_<hash>_<table>` (le *hash* : les 8 premiers caractères du SHA-256 de son identifiant, deux plugins ne partagent jamais une table) ;
- lire un fichier, lancer un programme, utiliser une classe Java, lire les variables d'environnement ;
- joindre un site qui n'est pas dans sa liste, un site en HTTP, ou une adresse du réseau local (le serveur lui-même, un boîtier, la box…), même par une redirection ;
- occuper le serveur indéfiniment : chaque appel est limité (nombre d'instructions, durée). Un plugin qui boucle est interrompu, puis redémarré.

## Installer un plugin

Dans le client : **Serveur › Plugins serveur** (administrateurs).

1. **Envoyer l'archive** (`.tbsplugin`). Rien ne tourne encore : le serveur vérifie l'archive et la garde **en attente**.
2. **Lire ce qu'il demande** : chaque permission, chaque site, chaque table. Pour une mise à jour, ce qui est **nouveau** par rapport à la version installée est signalé.
3. **Approuver** : il est installé avec exactement ces permissions et ces sites, puis démarré (ou non, si vous voulez d'abord le régler). **Refuser** supprime l'archive en attente ; la version installée, s'il y en a une, reste.
4. **Régler** ses paramètres (une clé d'API, une position…). Les paramètres secrets ne sont jamais renvoyés au client une fois enregistrés.

Le serveur ne lance que l'archive approuvée : si le fichier change sur le disque, le plugin ne démarre plus (« approuvez-le de nouveau »). Une nouvelle version doit toujours être approuvée.

## Le journal d'un plugin

Chaque plugin a son journal (ce qu'il écrit, ses erreurs, ses démarrages) dans sa fiche. Ses tâches et ses routes y sont listées.

## Supprimer un plugin

**Supprimer** arrête le plugin et efface son archive. Cochez **« ses données aussi »** pour effacer ses tables ; sinon elles restent dans la base (et le plugin les retrouve s'il est réinstallé). Rien d'autre de la base n'est touché.

## Plusieurs serveurs sur la même base

Les routes sont servies par chaque serveur. Une tâche ne tourne que sur **un serveur à la fois** (un verrou MySQL, comme pour les alertes).

## Les clients et les plugins serveur

Un plugin qui a la permission `client` envoie une partie aux clients : une page, un panneau dans une salle… Un client ne la charge **que si son utilisateur accepte les plugins du serveur** (Plugins › Plugins du serveur, dans le client Angular et le client natif).

## Réglages

| Variable | Effet |
|---|---|
| `THERMOBOX_PLUGINS=false` | Aucun plugin ne tourne sur ce serveur (ils restent installés) |
| `THERMOBOX_DATA_DIR` | Les plugins sont dans `plugins/` de ce dossier (`state.json` : ce qui a été approuvé) |

Vérifier que le moteur JavaScript fonctionne avec votre Java :

```bash
java -jar RestServer.jar --check-plugins
```

Le moteur (GraalJS) tourne sur une JVM ordinaire, sans GraalVM : en mode interprété, largement suffisant pour des plugins. Les messages `restricted method` / `sun.misc.Unsafe` de Java 24+ disparaissent avec `--enable-native-access=ALL-UNNAMED` (déjà dans le manifeste de `RestServer.jar`) et `--sun-misc-unsafe-memory-access=allow` (déjà dans l'image Docker).
