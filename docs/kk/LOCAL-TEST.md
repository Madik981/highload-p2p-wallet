# Windows жүйесіндегі бөлек стендті тексеру

[Русская версия](../LOCAL-TEST.md) · [README](README.md) · [Қорғауда көрсету](DEMO.md)

Docker Desktop ішінде Linux контейнерлерін қосып, репозиторийдің негізгі бумасында PowerShell ашыңыз. Барлық команданы бір терезеде орындаңыз. Жоба атауы томдарды, желіні және контейнерлерді негізгі әмияннан бөледі. Мұндай жоба бар болса, бұрынғы деректері қолданылады. Бос стенд үшін жаңа атау таңдаңыз.

```powershell
$env:COMPOSE_PROJECT_NAME = "p2p-wallet-test"
$env:WALLET_PORT = "18173"
docker compose up -d --build --wait --wait-timeout 360
docker compose ps -a
```

`wallet-schema` және `topic` үшін `Exited (0)` қалыпты. Алты MariaDB түйіні `healthy` күйіне жеткенше күтіңіз. [Клиент](http://127.0.0.1:18173/) пен [Swagger UI](http://127.0.0.1:18173/docs) ашыңыз. Алғашқы іске қосуда Java жүктелуін күтіңіз. Бөлек жасырын терезені қолданыңыз. Бір хосттың әртүрлі порттарында cookie ортақ.

## Браузерде тексеру

1. Жаңа логин мен кемінде сегіз таңбалы құпиясөз арқылы тіркеліңіз. Негізгі шоттың қалдығы — 0 ₸.
2. Шотты 1 000 ₸ сомасына толықтырып, №5 шотқа 125,25 ₸ жіберіңіз. Күтілетін қалдық — 874,75 ₸.
3. Тағы 1 000 ₸ жіберіп көріңіз. Сұрау қабылданбағанда қалдық өзгермеуі керек.
4. Екінші браузер профилінде `demo5` логині мен `WalletDemo2026` құпиясөзін енгізіңіз. Сол UUID бар кіріс аударымын табыңыз. Кідіріс болса, тарихты жаңартыңыз.
5. Алушы ретінде қайтарымды растап, жіберушінің тарихын жаңартыңыз. Екі байланысты түбіртек пен 1 000 ₸ қалдықты тексеріңіз.

## Автоматты тексеру

GNU Make 4+ пен Git for Windows болса, `make auth defense consistency demo audit` орындаңыз. Make жоқ болса, төмендегі командаларды қолданыңыз. Бір нұсқаны таңдаңыз. Сынақтар оқу жазбаларын қосады, тек `audit` деректерді оқумен шектеледі.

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

201, 200, 409 және PASS жолдарын [хаттамамен](RESULTS.md) салыстырыңыз. Толық `make defense` командасы үш дерекқордың SQL нәтижесін де көрсетеді. Іске қосу қатесі болса, `docker compose logs --tail 100 leader1 leader2 leader3 wallet-schema` журналын және [қалпына келтіру тәртібін](DEFENSE.md) қараңыз.

## Деректерді сақтап тоқтату

Тізімде тек сынақ жобасының контейнерлері бар екенін тексеріңіз. Тоқтатқан соң PowerShell терезесін жабыңыз. Қайта қосқанда екі айнымалыны да қайта орнатыңыз.

```powershell
docker compose ps -a
docker compose down
```
