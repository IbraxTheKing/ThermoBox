# Dépannage

| Symptôme | Cause et solution |
|---|---|
| Le serveur s'arrête au démarrage avec un message sur une variable | Une valeur invalide (`THERMOBOX_DRIVER`, URL MQTT, `THERMOBOX_JWT_SECRET` trop court…) : le serveur refuse de démarrer plutôt que de prendre une valeur par défaut. Corrigez la variable citée. |
| `THERMOBOX_DB_USER` manquant, connexion refusée à MySQL | Vérifiez `THERMOBOX_DB_URL`, `THERMOBOX_DB_USER`, `THERMOBOX_DB_PASSWORD`, et que l'utilisateur peut créer des tables (migrations). |
| « UnsupportedClassVersionError », ou une mise à jour refusée pour la version de Java | ThermoBox demande **Java 25** depuis 27.1. Installez Java 25 sur la machine (dans Docker, l'image apporte son Java). |
| L'installation d'une mise à jour est refusée : « personne ne relancerait le serveur » | Le serveur a été lancé par `java -jar`. Lancez-le avec `scripts/thermobox-rest.sh` (ou l'image Docker), qui le relance après une mise à jour. |
| « the server does not start: HTTPS is required… » | HTTPS est obligatoire et ne peut pas marcher : la fin du message dit pourquoi (port pris, fichier absent ou illisible, certificat expiré, clé d'un autre certificat). Le serveur n'ouvre pas HTTP à la place, exprès. |
| Le client web ne joint plus le serveur, « CORS » dans la console du navigateur | Son adresse n'est pas dans `THERMOBOX_CORS_ALLOWED_ORIGINS` (avec `https://`, le port s'il y en a un, sans chemin). Le journal du serveur donne l'origine refusée. |
| S'inscrire répond `403` ou `429` | Inscriptions fermées ou limitées : [Premier compte et utilisateurs](Premier-compte-et-utilisateurs). |
| « the headers X-Forwarded-* of … are ignored » | Votre reverse proxy n'est pas déclaré : ajoutez son adresse à `THERMOBOX_TRUSTED_PROXIES`. |
| « the broker … refused the server » | Compte du broker faux, ou certificat non reconnu : `THERMOBOX_MQTT_USER`, `THERMOBOX_MQTT_PASSWORD`, `THERMOBOX_MQTT_CA`. |
| Un compte ne peut rien faire, `403 password_change_required` | Son mot de passe est provisoire : il doit le changer (le client le propose à la connexion). |
| La connexion répond `401 provisional_expired` | Le mot de passe provisoire a expiré : un ADMIN en donne un nouveau. |
| Un nouvel utilisateur ne voit aucune salle | Un compte créé n'a accès à rien tant qu'un ADMIN ne lui en donne pas ([Accès et groupes](Acces-et-groupes)). |
| Après la mise à jour en 27.1.1, plus de mesures, « broker … not reachable » | Le serveur simulait ses boîtiers parce que `THERMOBOX_DRIVER` n'était pas réglé ; le défaut est maintenant `mqtt`. Pour continuer à tester : `THERMOBOX_DRIVER=simulated`. |
| Aucune mesure n'arrive des boîtiers | Le broker de `THERMOBOX_MQTT_URL` répond-il ? Les mesures hors limites du serveur sont ignorées ([Boîtiers MQTT](Boitiers-MQTT)). |
| Les secrets des alertes ne marchent plus après un déménagement | `secrets.key` du dossier de données n'a pas suivi : copiez-la, ou saisissez les secrets de nouveau. |
| Retour à une version précédente impossible | La base a été migrée par la version récente : restaurez la sauvegarde faite avant la mise à jour ([Sauvegardes et restauration](Sauvegardes-et-restauration)). |

Le journal des modifications (client : **Serveur → Journal**) dit qui a changé quoi, et quand.
Ouvrez une [issue](https://github.com/IbraxTheKing/ThermoBox/issues) avec la version (`GET /api/v2/server`),
ce qui a été fait et le message d'erreur du serveur.
