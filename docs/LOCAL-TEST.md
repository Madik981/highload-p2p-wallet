# Проверка на отдельном стенде Windows

[Қазақша нұсқа](kk/LOCAL-TEST.md) · [README](../README.md) · [Показ на защите](DEMO.md)

Откройте Docker Desktop с Linux-контейнерами и PowerShell в корне репозитория. Все команды выполняйте в одном окне. Имя проекта отделяет тома, сеть и контейнеры от основного кошелька. Если проект с этим именем уже существует, он использует прежние данные. Для чистого запуска выберите новое имя.

```powershell
$env:COMPOSE_PROJECT_NAME = "p2p-wallet-test"
$env:WALLET_PORT = "18173"
docker compose up -d --build --wait --wait-timeout 360
docker compose ps -a
```

Для `wallet-schema` и `topic` ожидается `Exited (0)`. У шести узлов MariaDB дождитесь `healthy`. Откройте [клиент](http://127.0.0.1:18173/) и [Swagger UI](http://127.0.0.1:18173/docs). При первом запуске дайте Java время загрузиться. Используйте отдельное приватное окно. Cookie на одном хосте общие для разных портов.

## Проверка в браузере

1. Зарегистрируйтесь с новым логином и паролем от восьми символов. У основного счёта баланс 0 ₸.
2. Пополните счёт на 1 000 ₸ и переведите 125,25 ₸ на №5. Ожидаемый остаток — 874,75 ₸.
3. Попробуйте отправить ещё 1 000 ₸. После отказа остаток должен сохраниться.
4. Во втором профиле браузера войдите как `demo5` с паролем `WalletDemo2026`. Найдите входящий перевод с тем же UUID. При задержке обновите историю.
5. Подтвердите возврат получателем и обновите историю отправителя. Проверьте две связанные квитанции и баланс 1 000 ₸.

## Автоматические проверки

С GNU Make 4+ и Git for Windows выполните `make auth defense consistency demo audit`. Без Make используйте команды ниже. Выберите один вариант. Сценарии добавляют учебные записи, кроме `audit`, который только читает данные.

```powershell
docker compose --profile checks build checks
docker compose run --rm -T checks auth
$transferId = [guid]::NewGuid().ToString()
docker compose run --rm -T checks defense $transferId
docker compose run --rm -T checks consistency
docker compose run --rm -T checks scenarios
docker compose run --rm -T checks load 1000 32
docker compose run --rm -T checks audit
```

Сверьте 201, 200, 409 и строки PASS с [протоколом](RESULTS.md). Полная команда `make defense` дополнительно выводит SQL из трёх БД. При ошибке запуска посмотрите `docker compose logs --tail 100 leader1 leader2 leader3 wallet-schema` и [порядок восстановления](DEFENSE.md).

## Остановка с сохранением данных

Убедитесь, что список содержит только контейнеры тестового проекта. После остановки закройте окно PowerShell. При повторном запуске задайте обе переменные заново.

```powershell
docker compose ps -a
docker compose down
```
