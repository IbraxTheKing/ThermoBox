# Accès et groupes

Un ADMIN choisit ce que chaque utilisateur peut consulter : client, **Gérer → Utilisateurs**, bouton
**Accès** d'un utilisateur.

## Règles

- un **ADMIN** voit et gère tout, quels que soient les accès enregistrés ;
- un **MANAGER** ou un **VIEWER** a accès soit à tout, soit seulement à des éléments choisis ;
- un accès à un bâtiment ou à un étage couvre tout ce qu'il contient (étages, salles, boîtiers),
  y compris ce qui y sera ajouté plus tard ;
- les accès s'additionnent, il n'y a pas de refus explicite : aucune règle ne peut en contredire une autre ;
- les bâtiments et étages qui contiennent un élément accessible sont visibles par leur nom seulement,
  sans leurs données (leur moyenne parlerait des salles non autorisées) ;
- un MANAGER n'envoie de consigne qu'aux éléments auxquels il a accès.

Les accès sont vérifiés par le serveur à chaque requête (listes, recherches, détails, photos,
températures, consignes). Un élément non autorisé répond comme un élément inexistant, même avec son
identifiant tapé dans l'URL. Un changement d'accès s'applique dès la requête suivante.

## Nouveaux comptes

Un compte créé (y compris par l'inscription publique ou un import) n'a accès à **rien** tant qu'un ADMIN
ne lui en donne pas ; un ADMIN rétrogradé non plus. Les comptes d'avant cette fonctionnalité ont gardé
l'accès à tout.

## Groupes

Un ADMIN crée des groupes (**Gérer → Utilisateurs et groupes**) : chaque membre voit en plus les
bâtiments, étages et salles du groupe, avec ce qu'ils contiennent. Les accès d'un utilisateur sont les
siens plus ceux de tous ses groupes ; un utilisateur qui voit tout n'est pas limité par ses groupes.
