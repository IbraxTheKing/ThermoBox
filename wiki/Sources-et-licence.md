# Sources et licence (AGPL-3.0)

ThermoBox Server est sous licence **GNU Affero General Public License v3.0**
([LICENSE](https://github.com/IbraxTheKing/ThermoBox/blob/dev/LICENSE)). Comme la GPL, elle permet d'utiliser, d'étudier, de modifier et de
redistribuer le serveur ; elle ajoute que **quiconque utilise un serveur modifié à distance** (par le
réseau, par exemple depuis un client) doit pouvoir en obtenir les sources.

## Ce que fait le serveur

Chaque serveur donne l'adresse de ses sources, sans connexion :

```http
GET /api/v2/server/source
```

```json
{
  "license": "AGPL-3.0",
  "url": "https://github.com/IbraxTheKing/ThermoBox",
  "official": "https://github.com/IbraxTheKing/ThermoBox",
  "modified": false,
  "origin": "build",
  "note": null,
  "version": "27.1.0",
  "commit": "1c140ea…",
  "commitUrl": "https://github.com/IbraxTheKing/ThermoBox/tree/1c140ea…",
  "buildSource": "https://github.com/IbraxTheKing/ThermoBox"
}
```

Les clients l'affichent (Thermobox-Ng-Client : **À propos → Code source**, aussi depuis la page de
connexion). Par défaut, c'est le dépôt et le commit d'où vient la version installée : les workflows de
publication les inscrivent dans le build. Les notes de chaque version publiée disent aussi d'où elle
vient (dépôt, commit, branche, archive des sources, run de GitHub Actions), et un `SOURCE.txt` est
joint à ses fichiers.

## Vous faites tourner un fork

Donnez l'adresse de **votre** fork, et ce qu'il change, d'une de ces façons :

- client : **Serveur → Réglages → Sources du serveur** (ADMIN) ;
- API : `PUT /api/v2/server/source` avec `{"url": "https://github.com/vous/ThermoBox", "note": "ce que le fork change"}` ;
- variable d'environnement `THERMOBOX_SOURCE_URL` (déploiements automatisés).

Ordre de priorité : le réglage de l'ADMIN, puis la variable, puis le dépôt du build.
`DELETE /api/v2/server/source` revient au dépôt du build.

Compilez votre fork avec son adresse, pour qu'elle soit dans le build :

```bash
mvn -Pdeploy -DskipTests -Dthermobox.source=https://github.com/vous/ThermoBox -Dthermobox.commit=$(git rev-parse HEAD) package
```

Les sources doivent correspondre à la version qui tourne : publiez les modifications (un dépôt public,
une archive) avant de les mettre en service.
