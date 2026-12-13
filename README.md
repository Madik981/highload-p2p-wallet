# P2P-кошелёк

Локальный экзаменационный стенд для переводов в тенге. Клиент получает квитанцию после фиксации перевода в MariaDB Galera. История доступна с асинхронных фолловеров, а уведомление о зачислении появляется после обработки события в Kafka.

## Структура проекта

Корневой [pom.xml](pom.xml) объединяет пять Maven-модулей. Три приложения работают отдельными процессами на Java 17 и Spring Boot 3.5.13.

| Модуль | Java-пакет | Назначение |
|---|---|---|
| [api](api/src/main/java/kz/highload/api) | `kz.highload.api` | REST, валидация, балансы, перевод и история. Spring JDBC выполняет SQL через пулы трёх лидеров и трёх фолловеров |
| [relay](relay/src/main/java/kz/highload/relay) | `kz.highload.relay` | Принимает события API по HTTP, сохраняет в собственной PostgreSQL и публикует в Kafka |
| [worker](worker/src/main/java/kz/highload/worker) | `kz.highload.worker` | Spring Kafka читает события, записывает уведомления и отмечает крупные переводы |
| [contracts](contracts/src/main/proto) | `kz.highload.contracts` | Maven генерирует классы Protobuf для API и worker из одной схемы |
| [checks](checks/src/main/java/kz/highload/checks) | `kz.highload.checks` | Отдельная Java-программа для интеграционных сценариев и измерения нагрузки |

## Запуск в Docker

Понадобится Docker с Linux-контейнерами и Compose v2. Из корня репозитория выполните:

```sh
docker compose up -d --build
docker compose ps -a
```

При первом запуске Galera создаёт 64 демонстрационных счёта с номерами 1–64. На каждом по 100 000 ₸. API принимает суммы в тиынах: `amount_minor: 12500` означает 125 ₸. Контейнеры `topic` и `wallet-schema` должны завершиться с кодом 0. Брокерам и потребителю требуется некоторое время на первый выбор лидеров и назначение партиций.

Откройте **[P2P Wallet](http://127.0.0.1:8080/)**. Перейдите в «Регистрация», укажите логин и пароль от 8 символов. Вы сразу войдёте в новый кошелёк с нулевым балансом. Номер счёта виден рядом с логином. Нажмите «Пополнить» и выберите сумму от 0,01 до 100 000 ₸. Чтобы сделать перевод, введите номер счёта получателя и сумму в тенге, нажмите «Перевести». Нажатие на строку истории откроет квитанцию и статус уведомления. Кнопка обновления рядом с историей перечитывает и баланс.

[Веб-клиент](api/src/main/resources/static) раздаёт Spring Boot. Дополнительная сборка интерфейса не нужна. Для показа можно войти под логинами `demo1`–`demo64` с общим учебным паролем `WalletDemo2026`. Для показа двух пользователей откройте второе окно в режиме инкогнито. Вкладки одного профиля разделяют сессию. Если ответ потерян, нажмите «Повторить запрос» в той же вкладке. Ключ и тело операции сохраняются при обновлении страницы до получения результата.

Сервис `wallet-schema` автоматически применяет [db/auth.sql](db/auth.sql) при запуске Compose, включая ранее созданные тома. Пополнение через `POST /accounts/{accountId}/top-ups` использует ключ идемпотентности и JSON с полем `amount_minor`. Деньги тестовые, их источник — счёт №65 без логина. Его начальный резерв составляет 1 млрд ₸. На повторном запуске резерв сохраняется.

Для прямой работы с API откройте [Swagger UI](http://127.0.0.1:8080/docs) или используйте PowerShell:

```powershell
$url = 'http://127.0.0.1:8080'
$null = Invoke-RestMethod "$url/auth/login" -SessionVariable session -Method Post -ContentType 'application/json' -Body '{"login":"demo1","password":"WalletDemo2026"}'
$key = [guid]::NewGuid().ToString()
$headers = @{'Idempotency-Key' = $key}
$body = '{"sender_id":1,"recipient_id":2,"amount_minor":12500}'
Invoke-RestMethod -WebSession $session "$url/accounts/1"
Invoke-RestMethod -WebSession $session "$url/transfers" -Method Post -ContentType 'application/json' -Headers $headers -Body $body
Invoke-RestMethod -WebSession $session "$url/accounts/1"
Invoke-RestMethod -WebSession $session "$url/accounts/1/history?limit=3"
Invoke-RestMethod -WebSession $session "$url/transfers/$key/notification"
```

Первый POST возвращает `201`. Повтор с тем же ключом и телом возвращает ту же квитанцию и `200`. Для самостоятельного перевода нужен новый ключ. Изменение суммы под использованным ключом и нехватка средств дают `409`. Отказ по недостатку средств откатывается целиком. Пока обработчик не создал уведомление, его endpoint возвращает `202`. Для следующей страницы истории передайте `before`, равный `id` последней проводки на текущей странице.

### Выбор лидера и фолловера

В Swagger есть необязательный заголовок `X-Wallet-Leader` со значениями 1, 2 и 3. Для POST и баланса он выбирает пишущий узел. Для истории выбирается персональный фолловер с тем же номером. Без заголовка приложение чередует подключения. Повторите POST из примера с тем же ключом на другом лидере. В ответ придёт прежняя квитанция.

```powershell
$headers['X-Wallet-Leader'] = '2'
Invoke-RestMethod -WebSession $session "$url/transfers" -Method Post -ContentType 'application/json' -Headers $headers -Body $body
Invoke-RestMethod -WebSession $session "$url/accounts/1/history?limit=3" -Headers @{'X-Wallet-Leader'='3'}
```

## Проверки

В PowerShell 7 запустите `.\checks\auth.ps1` для проверки регистрации, прав доступа, лимитов, повторной отправки пополнения и повторного входа. Скрипт создаёт новый тестовый профиль с одним зачислением.

Выполняйте сценарии последовательно на демостенде. Они создают настоящие записи в учебном журнале.

```sh
docker compose run --rm --build checks scenarios
docker compose run --rm --build checks consistency
docker compose run --rm --build checks audit
docker compose run --rm --build checks load 1000 32
```

В PowerShell запустите `.\checks\replication.ps1`. Скрипт сверит пары лидер–фолловер, приостановит SQL-поток follower2, проведёт перевод на leader1 и покажет разницу между балансом на leader2 и историей с follower2. После возобновления репликации он дождётся новой проводки.

Команда `consistency` проверяет конкурентные списания, один UUID с разными суммами и границы правила проверки переводов. Затем она запускает `audit`. Отдельный запуск `audit` только читает данные и ждёт завершения доставки. Сверяются все таблицы шести узлов кошелька, события relay и результаты worker. На время сверки остановите внешнюю нагрузку. Результаты и ограничения описаны в [разборе требований](docs/EXAM.md).

Для проверки кворума самой Galera выполните `.\checks\galera-quorum.ps1` из корня проекта в PowerShell. Скрипт создаёт отдельный временный кластер, приостанавливает два узла, проверяет отказ в записи на оставшемся узле и восстановление работы. В конце он удаляет только свой временный проект и его тома.

Для проверки сбоя в PowerShell выполните `.\checks\quorum.ps1`. Скрипт остановит два брокера этого Compose-проекта, проведёт перевод, проверит ожидающую публикации запись в базе relay и вернёт брокеры. Он завершится успешно после получения уведомления.

Для остановки используйте `docker compose stop`. Именованные тома сохраняют базы и журнал Kafka. Чтобы выбрать другой порт, задайте `WALLET_PORT` перед запуском. Стенд использует демонстрационные учётные данные и счета без пользовательской аутентификации. Наружу опубликован только HTTP API на loopback-интерфейсе.

Параметры `load` задают число переводов и параллелизм. Запускайте проверки после загрузки баланса в веб-клиенте. Модуль `checks` обращается к контейнеру API через внутреннюю сеть Docker. Если установлен Make, доступны `make up`, `make demo`, `make load COUNT=5000 CONCURRENCY=64`, `make db`, `make kafka`, `make status` и `make down`.

## Запуск сервисов из IntelliJ IDEA

1. Откройте корневой `pom.xml` как Maven-проект, выберите JDK 17 и выполните Maven `clean package` из корня. Можно использовать встроенный Maven IDE. На этапе сборки в `contracts/target/generated-sources/protobuf/java` появятся классы контракта.
2. Выполните `make infra` или две команды ниже. Локальная конфигурация публикует лидеров на 13306–13308, фолловеров на 13309–13311, PostgreSQL сервисов relay и worker на 15432 и 15433, Kafka на 29092–29094. Все порты привязаны к 127.0.0.1.

   ```sh
   docker compose stop api relay worker
   docker compose -f compose.yaml -f compose.local.yaml up -d leader1 leader2 leader3 follower1 follower2 follower3 relay-db worker-db kafka1 kafka2 kafka3 topic
   ```

3. После успешного завершения `topic` запустите `ApiApplication`, `RelayApplication` и `WorkerApplication` с профилем `local`. В каталогах `.run` модулей лежат конфигурации с `-Dspring.profiles.active=local`. API слушает порт 8080.
4. Для возврата к полному стенду остановите три процесса IDE и выполните `docker compose up -d --build` без дополнительного файла Compose.

## Перенос из прежней версии PostgreSQL

Только для существующего старого тома `primary` и пустого нового кошелька. До первого запуска приложений остановите старые процессы и выполните команды из корня проекта. Импорт запускается однократно. Старое хранилище служит источником чтения. Новая установка с пустыми томами запускается обычной командой из раздела запуска.

```sh
docker compose stop api relay worker
docker compose --profile migration up -d --wait primary leader1 leader2 leader3 relay-db worker-db
docker compose run --rm --build checks migrate
docker compose --profile migration stop primary
docker compose up -d --build
```

## Материалы к экзамену

- [Критерии, баллы и доказательства по каждому требованию](docs/EXAM.md)
- [Архитектура, модель данных и сценарий защиты](docs/DEFENSE.md)
- [План проекта](docs/PLAN.md)
- [База API](db/wallet.sql), [база relay](db/relay.sql), [база worker](db/worker.sql), [контракт события](contracts/src/main/proto/transfer.proto), [конфигурация стенда](compose.yaml)
