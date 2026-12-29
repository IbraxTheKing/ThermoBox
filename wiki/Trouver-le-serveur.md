# Trouver le serveur

Les clients listent les serveurs ThermoBox du réseau local sur leur page de connexion : plus besoin de connaître l'adresse.

## Comment ça marche

1. Le serveur **s'annonce** (mDNS, service `_thermobox._tcp`, comme une imprimante). Il dit son nom, sa version, son adresse et son port HTTP : ce que `GET /api/v2/server` dit déjà à tout le monde.
2. Si rien n'est trouvé, le client peut **chercher** : il essaie les ports 8080 et 8443 des adresses de son propre réseau. Cela ne se fait que si l'utilisateur le demande.

| Client | Annonce | Recherche |
|---|---|---|
| Applications Android, iOS, Windows, macOS, Linux | oui | oui |
| Navigateur, PWA | non, les navigateurs ne le permettent pas | non |

## Le serveur n'apparaît pas

- `THERMOBOX_HTTP_HOST` doit être `0.0.0.0` (ou l'adresse de la machine). Avec `localhost`, seule la machine elle-même peut joindre le serveur, il ne s'annonce donc pas.
- **Docker** : l'annonce ne sort pas du réseau d'un conteneur, elle y est éteinte. La recherche le trouve quand même. Pour l'annonce, sous Linux : `network_mode: host` et `THERMOBOX_DISCOVERY=true`.
- Le pare-feu doit laisser passer le port 8080 (TCP) et 5353 (UDP).
- L'annonce ne traverse pas les routeurs : le client doit être sur le même réseau. Un Wi-Fi « invité » isole souvent les appareils.

## Ne pas s'annoncer

`THERMOBOX_DISCOVERY=false`.
