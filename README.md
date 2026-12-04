# IRC Client

Консольний IRC-клієнт на Java 21 для курсової роботи з ТРПЗ. Профілі
налаштувань зберігаються в PostgreSQL: локально через JDBC або через HTTPS API
сервісу налаштувань.

## Вимоги

- JDK 21 або новіший.
- Apache Maven.
- PostgreSQL 14+ для локального режиму або Docker для інтеграційних тестів.

## Збірка

```bash
mvn clean package
mvn -q dependency:build-classpath -Dmdep.outputFile=target/classpath.txt
```

Далі для запуску з усіма залежностями:

```bash
CP="target/classes:$(cat target/classpath.txt)"
```

## Локальний запуск

```bash
java -cp "$CP" ua.kpi.coursework.irc.Main \
  --db jdbc:postgresql://localhost:5432/irc \
  --db-user postgres \
  --db-password secret \
  --host 127.0.0.1 --port 6663 --nick student
```

Пріоритет налаштувань: `defaults < збережений профіль < параметри CLI`.
Команда `/server <host> <port>` вибирає профіль цього IRC-сервера, а `/nick`,
`/user` зберігають лише змінені поля.

## Сервіс API налаштувань

```bash
IRC_DB_URL=jdbc:postgresql://localhost:5432/irc \
IRC_DB_USER=postgres \
IRC_DB_PASSWORD=secret \
IRC_API_HOST=127.0.0.1 IRC_API_PORT=8080 \
java -cp "$CP" ua.kpi.coursework.irc.api.SettingsApiServer
```

Для HTTPS задайте `IRC_API_KEYSTORE` (PKCS12/JKS), `IRC_API_KEYSTORE_PASSWORD`
і за потреби `IRC_API_KEYSTORE_TYPE`. Без сховища ключів сервер працює через
HTTP і прив'язується лише до `localhost` — це режим для локальних тестів або
reverse proxy, що завершує TLS на тій самій машині. Віддалений клієнт вимагає
HTTPS; HTTP для нього дозволено тільки для loopback.

Клієнт використовує API, якщо задано `--api <url>` або `IRC_API_URL`:

```bash
java -cp "$CP" ua.kpi.coursework.irc.Main \
  --api https://irc.example.org/api/
```

Під час першого запуску клієнт реєструє інсталяцію (`POST /installations`) і
зберігає токен окремо для кожного базового URL API: у Windows Credential
Manager, а на інших платформах — у файлі
`~/.irc-client/tokens/<хеш-адреси>` з правами лише для власника. Перша
реєстрація захищена міжпроцесним блокуванням.

### Схема даних

- `irc_installations` — власники й SHA-256 хеші токенів.
- `irc_profiles` — профілі з ключем `(owner_id, host, port)`.
- `irc_owner_state` — останній вибраний IRC-сервер власника.
- `irc_schema_migrations` — застосовані версії міграцій.
- `irc_migration_audit` — спорні записи, зокрема дублікати `default`, які не
  видаляються автоматично.

### Маршрути API

| Метод | Шлях | Призначення |
| --- | --- | --- |
| `POST` | `/installations` | Реєстрація інсталяції, видача токена. |
| `GET` | `/settings?host=…&port=…` | Профіль конкретного IRC-сервера. |
| `GET` | `/settings` | Останній вибраний профіль. |
| `PATCH` | `/settings` | Часткове оновлення профілю. |
| `GET` | `/selection` | Останній явно вибраний IRC-сервер. |
| `POST` | `/selection` | Запам'ятати вибір IRC-сервера. |

Власника визначає токен у заголовку `Authorization: Bearer …`. Відповідь `401`
означає відхилений токен; клієнт не створює через це новий набір налаштувань.

## Тести

```bash
mvn test
REQUIRE_DB_TESTS=true mvn test
```

Інтеграційні тести PostgreSQL та API запускаються через Testcontainers, якщо
доступний Docker, або використовують `TEST_DB_URL`, `TEST_DB_USER`,
`TEST_DB_PASSWORD`.
