# API REST

L'API est sous **`/api/v2`**, en JSON. La documentation détaillée de chaque route est dans
[RestServer/README.md](https://github.com/IbraxTheKing/ThermoBox/blob/dev/RestServer/README.md#documentation-de-lapi).

## Sécurité

- Authentification : `POST /api/v2/auth/login` rend un **jeton JWT** (durée : `THERMOBOX_JWT_TTL_MINUTES`),
  à envoyer ensuite en `Authorization: Bearer <jeton>`.
- **Tout est protégé par défaut** : une route n'est publique qu'avec `@PublicEndpoint` (connexion,
  `GET /api/v2/server`, son logo, ses sources…). `@RequiresRole("ADMIN")` réserve une route à un rôle.
- Les accès aux bâtiments, étages et salles sont vérifiés dans `Business` : un élément non autorisé
  répond comme un élément inexistant.
- Un compte au mot de passe provisoire n'a que `auth/me`, `auth/logout` et `auth/password` ;
  le reste répond `403 {"code": "password_change_required"}`.
- Les écritures d'un ADMIN ou d'un MANAGER vont au journal (`@Audited("action")`, `GET /api/v2/audit`).

## Les familles de routes

| Préfixe | Rôle |
|---|---|
| `/auth` | Connexion, déconnexion, inscription, mot de passe, règles du mot de passe |
| `/invitations` | Invitations à créer un compte |
| `/hierarchy` | Arbre des bâtiments, étages, salles, boîtiers ; déplacer, renommer |
| `/rooms`, `/roomtemps`, `/temperatures` | Salles, consignes, mesures |
| `/climate` | Courbes, moyennes, statistiques (`/climate/averages?ids=…`) |
| `/favorites`, `/notifications` | Favoris et notifications de chaque utilisateur |
| `/users`, `/users/import`, `/groups`, `/users/{id}/access` | Comptes, import, groupes, accès |
| `/alerts` | Canaux, règles et historique des alertes |
| `/settings`, `/server` | Mode d'affichage ; nom, logo, limites, sources, ressources du serveur |
| `/updates` | Versions disponibles, contrôles, installation |
| `/audit` | Journal des modifications |

Hors de `/api` : `/health`, `/health/live` et `/health/ready`, l'état du serveur pour Docker ou une supervision.

`GET /api/v2/server` dit la version, les versions d'API et les **fonctionnalités** (`features`) du
serveur : un client s'y fie pour montrer ou cacher ce qu'un serveur plus ancien n'a pas. Ajoutez une
fonctionnalité à cette liste quand vous ajoutez une route que les clients doivent détecter.

## Ancienne API

L'API d'avant 26.12 (`/api/salles`, `/api/hierarchie`, `/api/climat`…, en français) répond toujours
à l'identique pour les clients existants, par le filtre `LegacyApi` : voir
[RestServer/README.md](https://github.com/IbraxTheKing/ThermoBox/blob/dev/RestServer/README.md#-ancienne-api-api-dépréciée). Les nouvelles routes
ne vont que dans `/api/v2`.
