# P2P-кошелёк

Локальный экзаменационный стенд для переводов в тенге. Клиент получает квитанцию, как только PostgreSQL зафиксирует перевод. История доступна с физической реплики, а уведомление о зачислении появляется после обработки события в Kafka.

## Структура проекта

Корневой [pom.xml](pom.xml) объединяет пять Maven-модулей. Три приложения работают отдельными процессами на Java 17 и Spring Boot 3.5.13.

| Модуль | Java-пакет | Назначение |
|---|---|---|
| [api](api/src/main/java/kz/highload/api) | `kz.highload.api` | REST, валидация, балансы, перевод и история. Spring JDBC выполняет SQL через отдельные пулы primary и standby |
| [relay](relay/src/main/java/kz/highload/relay) | `kz.highload.relay` | По расписанию читает outbox и после подтверждения Kafka отмечает опубликованные события |
| [worker](worker/src/main/java/kz/highload/worker) | `kz.highload.worker` | Spring Kafka читает события, записывает уведомления и отмечает крупные переводы |
| [contracts](contracts/src/main/proto) | `kz.highload.contracts` | Maven генерирует классы Protobuf для API и worker из одной схемы |
| [checks](checks/src/main/java/kz/highload/checks) | `kz.highload.checks` | Отдельная Java-программа для интеграционных сценариев и измерения нагрузки |

## Запуск в Docker

Понадобится Docker с Linux-контейнерами и Compose v2. Из корня репозитория выполните:

```sh
docker compose up -d --build
docker compose ps -a
```

При первом запуске PostgreSQL создаёт 64 демонстрационных счёта с номерами 1–64. На каждом по 100 000 ₸. API принимает суммы в тиынах: `amount_minor: 12500` означает 125 ₸. Технический контейнер `topic` должен завершиться с кодом 0. Брокерам и потребителю требуется некоторое время на первый выбор лидеров и назначение партиций.

Откройте [Swagger UI](http://127.0.0.1:8080/docs) или используйте PowerShell:

```powershell
$url = 'http://127.0.0.1:8080'
$key = [guid]::NewGuid().ToString()
$headers = @{'Idempotency-Key' = $key}
$body = '{"sender_id":1,"recipient_id":2,"amount_minor":12500}'
Invoke-RestMethod "$url/accounts/1"
Invoke-RestMethod "$url/transfers" -Method Post -ContentType 'application/json' -Headers $headers -Body $body
Invoke-RestMethod "$url/accounts/1"
Invoke-RestMethod "$url/accounts/2/history?limit=3"
Invoke-RestMethod "$url/transfers/$key/notification"
```

Первый POST возвращает `201`. Повтор с тем же ключом и телом возвращает ту же квитанцию и `200`. Для самостоятельного перевода нужен новый ключ. Изменение суммы под использованным ключом и нехватка средств дают `409`. Отказ по недостатку средств откатывается целиком. Пока обработчик не создал уведомление, его endpoint возвращает `202`. Для следующей страницы истории передайте `before`, равный `id` последней проводки на текущей странице.

## Проверки

Выполняйте сценарии последовательно на демостенде. Они создают настоящие записи в учебном журнале.

```sh
docker compose run --rm --build checks scenarios
docker compose run --rm --build checks load 1000 32
```

Для проверки сбоя в PowerShell выполните `.\checks\quorum.ps1`. Скрипт остановит два брокера этого Compose-проекта, проведёт перевод, проверит ожидающую запись в outbox и вернёт брокеры. Он завершится успешно после получения уведомления.

Для остановки используйте `docker compose stop`. Именованные тома сохраняют базы и журнал Kafka. Чтобы выбрать другой порт, задайте `WALLET_PORT` перед запуском. Стенд использует демонстрационные учётные данные и счета без пользовательской аутентификации. Наружу опубликован только HTTP API на loopback-интерфейсе.

Параметры `load` задают число переводов и параллелизм. Запускайте проверки после того, как откроется Swagger UI. Модуль `checks` обращается к контейнеру API через внутреннюю сеть Docker. Если установлен Make, доступны `make up`, `make demo`, `make load COUNT=5000 CONCURRENCY=64`, `make db`, `make kafka`, `make status` и `make down`.

## Запуск сервисов из IntelliJ IDEA

1. Откройте корневой `pom.xml` как Maven-проект, выберите JDK 17 и выполните Maven `clean package` из корня. Можно использовать встроенный Maven IDE. На этапе сборки в `contracts/target/generated-sources/protobuf/java` появятся классы контракта.
2. Выполните `make infra` или две команды ниже. Локальная конфигурация публикует PostgreSQL на портах 15432 и 15433, Kafka на 29092–29094. Все порты привязаны к 127.0.0.1.

   ```sh
   docker compose stop api relay worker
   docker compose -f compose.yaml -f compose.local.yaml up -d primary replica kafka1 kafka2 kafka3 topic
   ```

3. После успешного завершения `topic` запустите `ApiApplication`, `RelayApplication` и `WorkerApplication` с профилем `local`. В каталогах `.run` модулей лежат конфигурации с `-Dspring.profiles.active=local`. API слушает порт 8080.
4. Для возврата к полному стенду остановите три процесса IDE и выполните `docker compose up -d --build` без дополнительного файла Compose.

## Материалы к экзамену

- [Критерии, баллы и доказательства по каждому требованию](docs/EXAM.md)
- [Архитектура, модель данных и сценарий защиты](docs/DEFENSE.md)
- [План проекта и заключительный этап с клиентом](docs/PLAN.md)
- [SQL-схема](db/01-schema.sql), [контракт события](contracts/src/main/proto/transfer.proto), [конфигурация стенда](compose.yaml)
