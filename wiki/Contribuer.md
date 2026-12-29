# Contribuer

Merci de contribuer à ThermoBox ! Une contribution est acceptée quand elle respecte ces règles.

## Avant de commencer

- **Ouvrez une issue** pour une fonctionnalité ou un gros changement, avant d'écrire le code : on se
  met d'accord sur ce qu'il faut faire.
- Une **faille de sécurité** ne se signale pas dans une issue publique : écrivez au mainteneur
  ([IbraxTheKing](https://github.com/IbraxTheKing)).

## Branches et pull requests

- Partez de la bonne branche, avec le bon préfixe ([Branches et versions](Branches-et-versions)) :
  `feature/` depuis `dev/` pour une fonctionnalité, `dhotfix/` pour un bug de `dev/`, `hotfix/` pour un
  bug de la stable, `security/` / `dsecurity/` pour une faille.
- **Une pull request = un sujet**, assez petite pour être relue. Décrivez ce qui change, pourquoi, et
  comment c'est testé.
- La **CI doit être verte** (build Java 25 et tous les tests). Ne désactivez pas, ne sautez pas un test
  pour la faire passer : corrigez la cause.
- Pas de fusion sans relecture du mainteneur.

## Code

- **Kotlin**, sur la JVM 25. Le code, les noms, la base et l'API sont **en anglais** ; les textes
  montrés aux utilisateurs par les clients sont en français (et traduits).
- Respectez les couches ([Architecture](Architecture)) : les règles dans `Business`, le SQL dans
  `Persistence`, rien de métier dans une ressource REST.
- Les **commentaires disent pourquoi**, pas ce que fait la ligne ; une classe ou une fonction publique a
  sa KDoc. Gardez le style du fichier que vous modifiez.
- **Tout ce qui se configure passe par une variable `THERMOBOX_*`**, documentée dans
  [Configuration](Configuration) ; aucun secret dans le code ni dans le dépôt.
- **Sécurité** : une route est protégée par défaut ; vérifiez les accès aux éléments dans `Business` ;
  validez toute entrée (taille, format) ; ne renvoyez jamais un secret ; une adresse appelée par le
  serveur (webhook…) est vérifiée contre le réseau local.
- **Compatibilité** : l'ancienne API et les anciens topics MQTT continuent de répondre ; une nouvelle
  route est annoncée dans les `features` de `GET /api/v2/server`.

## Base de données

- Un changement de schéma = **une nouvelle migration Flyway** ; une migration publiée ne se modifie jamais.
- Testez-la sur une base remplie, et dites dans la pull request si elle rend la version non
  rétrocompatible ([Base de données](Base-de-donnees)).

## Tests

- Un bug corrigé vient avec le test qui l'aurait vu ; une fonctionnalité, avec ses tests.
- Le SQL se teste contre une vraie base (`JdbcDataServicesTest`, voir [Compiler et tester](Compiler-et-tester)).

## Documentation

- Une variable, une route ou un comportement d'administration nouveau : mettez à jour le **wiki**
  (dossier `wiki/` du dépôt) dans la même pull request, et le README du module concerné.
- Le README principal reste court : il présente le projet et renvoie au wiki.

## Licence

ThermoBox est sous **AGPL-3.0**. En proposant une contribution, vous acceptez qu'elle soit publiée
sous cette licence. N'ajoutez pas de code ou de dépendance dont la licence n'est pas compatible avec
l'AGPL-3.0.
