# Compiler et tester

## Prérequis

- **JDK 25** (Temurin conseillé) : le bytecode est en Java 25 (`<release>25</release>`, `jvmTarget 25`).
- **Maven 3.9+**.
- Pour les tests complets : **MySQL 8** (ou MariaDB) et un broker **MQTT** (Mosquitto).

```bash
mvn -B verify                                # compile et lance les tests
mvn -B -Pdeploy -DskipTests package          # RestServer.jar, base.jar dans deploy/
```

Lancer le serveur en développement : la classe `ax.ibr.thermobox.restserver.MainKt` du module
`RestServer` depuis l'IDE, avec les variables de [Configuration](Configuration) (au moins la base et
`THERMOBOX_JWT_SECRET`). Voir aussi [RestServer/README.md](https://github.com/IbraxTheKing/ThermoBox/blob/dev/RestServer/README.md#lancer-en-développement).

## Les tests

| Ce qui est testé | Ce qu'il faut |
|---|---|
| Règles, calculs, versions, mises à jour, alertes, sécurité… (la plupart) | rien |
| `JdbcDataServicesTest` : le SQL contre une vraie base | `THERMOBOX_TEST_DB_URL`, `THERMOBOX_TEST_DB_USER`, `THERMOBOX_TEST_DB_PASSWORD` : une base **vidée avant chaque test** ; sinon ces tests sont sautés |
| Services qui ouvrent la base (fabriques…) | `THERMOBOX_DB_URL`, `THERMOBOX_DB_USER`, `THERMOBOX_DB_PASSWORD` |
| `MqttSendReceiverTest` | un broker sur `localhost:1883` |

Avec Docker, pour tout avoir en local :

```bash
docker run -d --name tb-mysql -e MYSQL_ROOT_PASSWORD=root -e MYSQL_DATABASE=thermobox \
  -e MYSQL_USER=thermobox -e MYSQL_PASSWORD=thermobox -p 3306:3306 mysql:8.4
docker run -d --name tb-mqtt -p 1883:1883 eclipse-mosquitto:2 mosquitto -c /mosquitto-no-auth.conf
export THERMOBOX_DB_URL=jdbc:mysql://127.0.0.1:3306/thermobox THERMOBOX_DB_USER=thermobox THERMOBOX_DB_PASSWORD=thermobox
export THERMOBOX_TEST_DB_URL=$THERMOBOX_DB_URL THERMOBOX_TEST_DB_USER=thermobox THERMOBOX_TEST_DB_PASSWORD=thermobox
export THERMOBOX_JWT_SECRET=dev-only-secret-of-at-least-thirty-two-bytes
mvn -B verify
```

Les tests sont en Kotlin (JUnit 5, Mockito) dans `src/test/kotlin` de chaque module (quelques-uns en
Java). Un test JUnit ne renvoie rien : une fonction `fun \`…\`() = x.use { … }` qui finit par une
valeur n'est **pas exécutée** (JUnit le signale seulement par un avertissement).

## CI

Le workflow **CI** (`.github/workflows/ci.yml`) tourne sur chaque pull request et à chaque push de
`main`, `dev`, `dev/**` et `release/**` : il vérifie que c'est Java 25 qui tourne, puis `mvn -Pdeploy
verify` avec tous les tests, contre MySQL 8.4 et Mosquitto. Une pull request n'est fusionnée qu'avec
une CI verte. **Qodana** analyse aussi le code de chaque pull request.
