# Premier compte et utilisateurs

## Rôles

| Rôle | Peut |
|---|---|
| `ADMIN` | Tout : utilisateurs, accès, groupes, réglages du serveur, alertes, mises à jour, journal |
| `MANAGER` (gestionnaire) | Consulter et envoyer des consignes aux éléments auxquels il a accès |
| `VIEWER` (lecteur) | Consulter les éléments auxquels il a accès |

Le dernier ADMIN ne peut être ni supprimé ni rétrogradé : personne ne pourrait plus gérer le serveur.

## Premier compte

Au démarrage, si la base n'a **aucun utilisateur**, le serveur crée un compte **ADMIN** (`admin`, ou
`THERMOBOX_ADMIN_USERNAME`). Son mot de passe est `THERMOBOX_ADMIN_PASSWORD` s'il est donné, sinon il
est tiré au hasard et écrit dans `<dossier de données>/first-admin-password.txt`, lisible par le seul
propriétaire du fichier : jamais dans la console ni dans les journaux (la console dit seulement où le
trouver). Il est **provisoire** : à remplacer à la première connexion, le fichier est alors effacé.

## Importer des utilisateurs

Un ADMIN crée d'un coup les comptes d'une liste (client : **Gérer → Accès → Importer**) :

1. **la liste** : un fichier Excel (`.xlsx`) ou CSV (`;`, `,` ou tabulation ; UTF-8 ou Windows-1252),
   10 Mo et 20 000 lignes au plus ; ou une **base de données** déclarée sur le serveur (ci-dessous) ;
2. **les colonnes** : le serveur en propose une pour chaque champ (« Prénom », « Nom », « Courriel »,
   « Identifiant », « Rôle »…), l'admin corrige ;
3. **la vérification** : chaque ligne est à créer, en doublon ou invalide, avec la raison ; sans
   identifiant, il est fait des noms (`jdupont`, puis `jeandupont`…) ;
4. **la confirmation** : les lignes valides deviennent des comptes, chacun avec son **mot de passe
   provisoire** (12 signes tirés au hasard), à remettre à la personne (le client les copie, les
   télécharge ou imprime une fiche par personne). Le serveur n'en garde que le hachage BCrypt.

Les listes lues restent en mémoire seulement, une demi-heure au plus ; rien de leur contenu ne va dans
les journaux.

### Importer d'une autre base de données

Déclarée par l'administrateur du serveur, jamais depuis l'interface, dans un fichier JSON
(`THERMOBOX_IMPORT_SOURCES`, sinon `<dossier de données>/import-sources.json`) :

```json
[
  {
    "name": "Annuaire RH",
    "url": "jdbc:mysql://rh.exemple.local:3306/rh",
    "user": "thermobox_lecture",
    "passwordEnv": "RH_DB_PASSWORD",
    "query": "SELECT prenom, nom, mail AS courriel FROM employes WHERE actif = 1"
  }
]
```

Le mot de passe est dans la variable nommée par `passwordEnv`, jamais dans le fichier. La connexion est
en lecture seule, la requête limitée à 30 s et 20 000 lignes. MySQL et MariaDB sont fournis ; pour une
autre base (PostgreSQL, SQL Server, Oracle…), déposez son pilote JDBC (`.jar`) dans
`<dossier de données>/jdbc-drivers/`. Donnez un compte qui ne peut que lire.

## Mots de passe provisoires

Un compte importé, le premier compte, ou un compte dont un ADMIN a réinitialisé le mot de passe est
**provisoire** : tant que la personne ne l'a pas changé, le serveur ne lui répond que pour se
déconnecter ou changer son mot de passe. Le nouveau mot de passe fait 10 caractères au moins, avec
lettres et chiffres, différent du nom du compte et du provisoire.

Un mot de passe provisoire **expire** (`THERMOBOX_PROVISIONAL_PASSWORD_DAYS`, 7 jours par défaut, ou
le choix de l'admin à l'import) : la connexion est alors refusée et un ADMIN en donne un nouveau
(client : la fiche de l'utilisateur, ou `POST /api/v2/users/{id}/provisional-password`).
