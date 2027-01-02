# Plugins serveur

Un plugin serveur ajoute une fonction à ThermoBox **sans toucher à son code** : récupérer la météo et la garder à côté des salles, calculer un indicateur chaque nuit, exposer une petite API pour les clients… Il est écrit en JavaScript et tourne **dans le serveur**, enfermé dans un bac à sable.

> Page pour les administrateurs. Pour écrire un plugin : [Écrire un plugin serveur](Ecrire-un-plugin-serveur).

## PluginEngine : une option du serveur

Un serveur ThermoBox **n'a pas** de support des plugins au départ : le moteur qui les exécute, `PluginEngine.jar` (GraalJS, environ 40 Mo), est un paquet à part. Sans lui, rien n'occupe le disque ni la mémoire, et les clients n'affichent rien des plugins du serveur.

Pour l'installer, dans le client Angular ou natif : **Serveur › Plugins › Installer PluginEngine** (administrateurs). Le serveur :

1. télécharge `PluginEngine.jar` depuis la release GitHub de **sa version**, ou de celle que vous choisissez (SHA-256 vérifié, comme les mises à jour) ;
2. l'essaie (un petit plugin est démarré et appelé) avant de remplacer quoi que ce soit ;
3. le charge, **sans redémarrer**, et démarre les plugins déjà approuvés.

### Choisir la version de PluginEngine

Le moteur a sa propre version : un serveur 27.1 LTS peut recevoir le PluginEngine 27.2 dès qu'il sort, sans changer de version de serveur. La page liste les versions publiées et dit, pour chacune, si elle convient. Les préversions n'apparaissent que sur le canal des préversions, ou si votre serveur en est une.

**Changer de moteur ne casse pas vos plugins** :

- chaque plugin déclare les versions de PluginEngine avec lesquelles il marche ;
- un moteur incompatible avec un plugin **activé** est refusé, l'ancien reste en place et la page nomme le plugin. Mettez-le à jour, ou désactivez-le ;
- si un plugin qui tournait ne démarre plus avec le nouveau moteur, l'ancien est remis tout seul ;
- un nouveau moteur garde toutes les fonctions des précédents : c'est vérifié à chaque modification du code.

Après une mise à jour du serveur, un moteur plus ancien que lui est mis à jour tout seul au démarrage, avec les mêmes garanties. Un moteur plus récent, que vous avez choisi, est gardé.

**Retirer PluginEngine** (même page) arrête les plugins et supprime le fichier. Les plugins, leurs réglages et leurs tables restent : ils repartent si vous le réinstallez. La mémoire est entièrement rendue au redémarrage suivant.

**Serveur sans Internet** (ou compilé par vous) : déposez le `PluginEngine.jar` voulu dans `engine/` du dossier de données (`THERMOBOX_DATA_DIR`), puis cliquez sur Installer. Ce fichier ne s'envoie pas depuis un client : c'est du code exécuté avec tous les droits du serveur, seul quelqu'un qui a accès à la machine peut le choisir.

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

### La limite de cette protection

Les plugins tournent **dans le processus du serveur**. Leur code est enfermé par GraalJS (aucune classe Java, aucun fichier, aucun
programme, des appels limités), mais ce n'est pas l'isolation d'un conteneur ou d'un processus à part : ils partagent sa mémoire et son
processeur, et une faille de GraalJS ou de ThermoBox pourrait leur ouvrir le serveur. N'approuvez que des plugins dont vous
connaissez l'auteur, avec le moins de permissions possible, et gardez PluginEngine à jour.

Pour le réseau, l'adresse du site est vérifiée puis utilisée telle quelle : un site dont le DNS change de réponse entre la
vérification et la connexion (*DNS rebinding*) ne mène pas au réseau local.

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
| `THERMOBOX_PLUGINS=false` | Aucun plugin sur ce serveur, et PluginEngine ne peut pas être installé depuis un client |
| `THERMOBOX_DATA_DIR` | PluginEngine est dans `engine/`, les plugins sont dans `plugins/` de ce dossier (`state.json` : ce qui a été approuvé) |

Vérifier qu'un moteur fonctionne avec votre serveur et votre Java, sans rien installer :

```bash
java -jar RestServer.jar --check-plugins PluginEngine.jar
```

Le moteur (GraalJS) tourne sur une JVM ordinaire, sans GraalVM : en mode interprété, largement suffisant pour des plugins.
