# Écrire un plugin serveur

Un plugin serveur est une archive zip (extension `.tbsplugin`) :

```
plugin.json        le manifeste : ce que le plugin est et ce qu'il demande
server.js          son code (« main »)
client/            facultatif : la partie envoyée aux clients (un plugin client, avec son plugin.json)
```

Limites : 5 Mo, 200 fichiers, 20 Mo une fois décompressée.

## plugin.json

```json
{
  "id": "ax.ibr.weather",
  "name": "Météo",
  "version": "1.0.0",
  "description": "La météo du site, à côté des salles.",
  "author": "IbraxTheKing",
  "license": "AGPL-3.0",
  "homepage": "https://github.com/IbraxTheKing/Thermobox-Plugins",
  "minServer": "27.1",
  "engine": "27.1",
  "main": "server.js",
  "permissions": ["rooms.read", "storage", "network", "tasks", "routes", "client"],
  "network": ["api.open-meteo.com"],
  "tables": {
    "weather": {
      "columns": { "at": "datetime", "temperature": "number", "code": "integer" },
      "indexes": [["at"]]
    }
  },
  "settings": [
    { "key": "latitude", "label": "Latitude", "type": "number", "default": 49.44 },
    { "key": "longitude", "label": "Longitude", "type": "number", "default": 1.1 }
  ],
  "client": "client"
}
```

- `id` : nom de domaine inversé (`ax.example.nom`), minuscules, chiffres, points et tirets.
- `engine` : **obligatoire**, les versions de PluginEngine avec lesquelles le plugin marche. `"27.1"` : la 27.1 et les suivantes (le bon choix en général, un nouveau moteur garde les fonctions des précédents). `{ "min": "27.1", "max": "27.6" }` : jusqu'à la 27.6 comprise, si vous dépendez de quelque chose qui peut changer ; le serveur refusera alors un moteur plus récent tant que le plugin est activé.
- `minServer` : facultatif, la version du serveur lui-même.
- `permissions` : voir [Plugins serveur](Plugins-serveur). Le serveur refuse un manifeste incohérent (des sites sans `network`, des tables sans `storage`, `client` sans dossier…).
- `network` : des noms d'hôtes (`api.example.org`, ou `*.example.org` pour ses sous-domaines). Pas d'adresse IP, pas de port.
- `tables` : jusqu'à 10 tables de 40 colonnes. Types : `string` (255 caractères, indexable), `text` (60 000, non indexé), `integer`, `number`, `boolean`, `datetime`. Chaque table a en plus `id`, `created_at` et `updated_at`, remplis par le serveur. Une nouvelle version peut ajouter des tables et des colonnes ; celles qui disparaissent du manifeste sont gardées.
- `settings` : `string`, `text`, `number`, `integer`, `boolean` ; `"secret": true` pour une clé d'API (jamais renvoyée au client).

## L'API `thermobox`

Le code est exécuté une fois au démarrage du plugin : il y déclare ses tâches et ses routes. Tout est **synchrone** (pas de `fetch`, pas de Promise : `thermobox.http.get` attend la réponse).

```js
// Journal (visible dans la fiche du plugin) ; console.log y va aussi
thermobox.log.info('démarré', thermobox.plugin.version);

// Paramètres réglés par l'administrateur (ou leur valeur par défaut)
const lat = thermobox.settings.get('latitude');

// Ses tables (permission storage)
const weather = thermobox.db.table('weather');
weather.insert({ at: new Date(), temperature: 4.5, code: 3 });
weather.find({ at: { gte: new Date(Date.now() - 86400e3) } }, { orderBy: '-at', limit: 24 });
weather.findOne({ code: [1, 2, 3] });                 // une liste : « in »
weather.update({ id: 12 }, { temperature: 5 });
weather.delete({ at: { lt: '2026-01-01T00:00:00Z' } });
weather.count({});
// Opérateurs : eq (par défaut), ne, lt, lte, gt, gte, in, like (% et _ cherchés tels quels)

// ThermoBox, en lecture (rooms.read, climate.read)
thermobox.rooms.list();                 // [{ id, name, kind: 'building'|'floor'|'room', parent, children }]
thermobox.climate.current(12);          // { id, average, setpoint, setpointFrom }
thermobox.climate.history(12, from, to); // [{ date, value }], 400 jours au plus

// Internet (network), seulement les sites approuvés, en HTTPS, 2 Mo et 10 s au plus, 60 requêtes par minute
const r = thermobox.http.get('https://api.open-meteo.com/v1/forecast?latitude=' + lat + '&longitude=1.1&current=temperature_2m');
if (r.ok) thermobox.log.info(r.json().current.temperature_2m);
thermobox.http.post(url, { a: 1 }, { headers: { Authorization: 'Bearer …' } });

// Tâches (tasks) : toutes les N minutes (1 minute à 7 jours), déclarées au démarrage
thermobox.tasks.every(60, 'releve', () => { /* … */ });

// Routes (routes) : GET /api/v2/plugin-api/ax.ibr.weather/now, pour tout utilisateur connecté
thermobox.routes.get('/now', (req) => weather.findOne({}, { orderBy: '-at' }));
thermobox.routes.get('/room/:id', (req) => {
  // req : { method, path, params, query, body, user: { id, username, role } }
  // Ce qu'une route lit de ThermoBox se limite à ce que req.user peut voir
  const room = thermobox.rooms.get(req.params.id);
  if (!room) return thermobox.reply(404, { error: 'salle inconnue' });
  return { room: room.name, weather: weather.findOne({}, { orderBy: '-at' }) };
});

// À l'arrêt (mise à jour, désactivation, arrêt du serveur)
thermobox.onStop(() => thermobox.log.info('arrêté'));
```

Les noms des en-têtes d'une réponse sont toujours en minuscules : `r.headers['content-type']`.

Les dates passent en ISO 8601 et sont gardées **en UTC** : `2026-12-19T20:00:00Z`, ou avec un décalage (`+01:00`, converti) ; sans indication, elles sont prises en UTC. Un `Date` est converti tout seul, et les colonnes `datetime` reviennent toujours avec leur `Z`.

### Limites d'un appel

20 millions d'instructions et 15 s au démarrage, 120 s pour une tâche, 20 s pour une route. Au-delà, l'appel est interrompu ; un plugin dont le contexte a été annulé redémarre.

## La partie client

Le dossier `client/` est un plugin client ordinaire (son `plugin.json`, son `main.js`), envoyé aux clients qui acceptent les plugins du serveur. Il appelle les routes de son plugin serveur avec `thermobox.api.get('/now')`, sans permission en plus. Pour qu'il marche dans **le client Angular et le client natif** sans rien réécrire, ses vues utilisent les composants déclaratifs (`view.show([...])`) : voir la documentation des plugins du client.

## Compatibilité

Tout ce qui est décrit ici pour un moteur existe encore dans les suivants, avec le même résultat. Côté code, trois choses le garantissent :

- `PluginEngine/src/test/resources/contract/27.1/server.js` utilise toute l'API de la 27.1 et n'est **jamais modifié** ; une fonction nouvelle va dans un nouveau dossier (`contract/27.2/`) ;
- `scripts/check-engine-compat.sh` installe le nouveau moteur sur les serveurs déjà publiés, et leurs moteurs sur le nouveau serveur (liste : `PluginEngine/compat.txt`) ;
- `thermobox-plugin-engine.properties` : `server-api`, ce que le moteur demande au serveur, et `plugins-from`, les plus anciens plugins qu'il accepte. Augmenter l'un ou l'autre laisse quelqu'un de côté.

## Essayer

1. `zip -r meteo.tbsplugin plugin.json server.js client`
2. Serveur › Plugins serveur › Envoyer, puis Approuver.
3. Le journal du plugin dit s'il a démarré, ses tâches et ses routes.

Le serveur doit avoir **PluginEngine** installé (Serveur › Plugins). `java -jar RestServer.jar --check-plugins PluginEngine.jar` vérifie le moteur sans rien lancer d'autre.

Le code du bac à sable : le module `PluginEngine/` (GraalJS et `thermobox-plugin-prelude.js`) ; les règles (manifeste, approbation, sites) : `Business/src/main/kotlin/ax/ibr/thermobox/business/plugins/`, les tables : `Persistence/…/plugins/PluginTables.kt`.
