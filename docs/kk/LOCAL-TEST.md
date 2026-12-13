# Windows-та P2P Wallet-ті өзіңіз тексеру

Командаларды Docker Desktop ашық кезде, `compose.yaml` тұрған бумада PowerShell арқылы орындаңыз. `p2p-wallet-test` атауы осы сынақ стендінің контейнерлері мен дерекқор томдарын бөлек ұстайды.

```powershell
docker --context desktop-linux compose -p p2p-wallet-test up -d --build --wait --wait-timeout 360
docker --context desktop-linux compose -p p2p-wallet-test ps -a
```

`wallet-schema` мен `topic` үшін `Exited (0)` қалыпты. Алғашқы іске қосуда Docker қажетті образдарды жүктеп, Java қолданбаларын жинайды. [Әмиян](http://127.0.0.1:8080/) · [Swagger UI](http://127.0.0.1:8080/docs)

## Браузерде бір аударымды тексеру

1. Әмиянды ашып, «Регистрация» арқылы жаңа логин мен кемінде 8 таңбалы құпиясөз енгізіңіз. Шот нөмірі шығып, баланс **0 ₸** болуы керек.
2. «Пополнить» арқылы **1 000 ₸** енгізіңіз. Түбіртек ашылып, баланс **1 000 ₸** болады.
3. №5 шотқа **125,25 ₸** аударыңыз. Баланс **874,75 ₸** болуы керек. Түбіртектегі аударым ID-сін белгілеңіз.
4. Әмиянды инкогнито терезесінде ашып, `demo5` логинімен және `WalletDemo2026` оқу құпиясөзімен кіріңіз. Тарихтан 125,25 ₸ кірісті ашып, аударым ID-сін салыстырыңыз. Тарихта жазба бірден көрінбесе, жаңарту батырмасын басыңыз.
5. Алғашқы терезеде №5 шотқа тағы **1 000 ₸** жіберіп көріңіз. «Недостаточно средств» хабарламасы шығып, баланс **874,75 ₸** болып қалады.

## PowerShell арқылы автоматты тексеру

Алдымен тексеру образын жинаңыз. Командаларды кезекпен орындаңыз. `auth`, `defense`, `consistency`, `scenarios` және `load` стендте сынақ операцияларын жасайды. `audit` деректерді оқып салыстырады.

```powershell
docker --context desktop-linux compose -p p2p-wallet-test --profile checks build checks
docker --context desktop-linux compose -p p2p-wallet-test run --rm -T checks auth
$transferId = [guid]::NewGuid().ToString()
docker --context desktop-linux compose -p p2p-wallet-test run --rm -T checks defense $transferId
docker --context desktop-linux compose -p p2p-wallet-test run --rm -T checks audit
```

- `auth` тіркелуді, шот иесінің рұқсаттарын, толықтыру шегін, қайталауды және қайта кіруді тексереді.
- `defense` бір UUID-мен үш лидерге жүгінеді. Күтілетін HTTP кодтары — `201`, `200`, `409`. Соңында worker хабарландыруы тексеріледі.
- `audit` оқиғалар өңделіп болған соң алты MariaDB түйіні мен екі PostgreSQL базасындағы деректерді салыстырады.

Қатарлас аударымдарды, Kafka арқылы қайта жеткізуді және жүктемені қосымша тексеру үшін мына командаларды орындаңыз.

```powershell
docker --context desktop-linux compose -p p2p-wallet-test run --rm -T checks consistency
docker --context desktop-linux compose -p p2p-wallet-test run --rm -T checks scenarios
docker --context desktop-linux compose -p p2p-wallet-test run --rm -T checks load 1000 32
docker --context desktop-linux compose -p p2p-wallet-test run --rm -T checks audit
```

Репликация кешігуі мен кворум сценарийлері [көрсету нұсқаулығында](DEMO.md). GNU Make қолдансаңыз, осы стендке бағыттау үшін алдымен PowerShell ішінде `$env:DOCKER_CONTEXT = 'desktop-linux'` және `$env:COMPOSE_PROJECT_NAME = 'p2p-wallet-test'` айнымалыларын орнатыңыз.

## Docker Desktop-ты жабар алдында

Тіркелгілер мен операциялар Docker томдарында сақталады. Galera кластерін жоспарлы тоқтатқанда алдымен қолданбалар мен фолловерлерді, одан кейін үш лидерді бір-бірлеп тоқтатыңыз. Соңғы лидер қайта іске қосуға қажетті күйді сақтайды.

```powershell
docker --context desktop-linux compose -p p2p-wallet-test stop api relay worker follower1 follower2 follower3
docker --context desktop-linux compose -p p2p-wallet-test stop leader3
docker --context desktop-linux compose -p p2p-wallet-test stop leader2
docker --context desktop-linux compose -p p2p-wallet-test stop leader1
docker --context desktop-linux compose -p p2p-wallet-test stop
```

Docker Desktop-ты қайта ашқаннан кейін сол жобаны қосыңыз. Әмиянға сақталған логинмен қайта кіріңіз.

```powershell
docker --context desktop-linux compose -p p2p-wallet-test up -d --wait --wait-timeout 360
```

Бұрын тіркелген логинмен кіру кезінде `/auth/login` сұрауы `503` қайтарса, алдымен дерекқорлардың күйін `docker --context desktop-linux compose -p p2p-wallet-test ps -a` командасымен тексеріңіз. Барлық лидерлер апаттық тоқтағаннан кейін Galera кластерін қалпына келтіру қажет болуы мүмкін. [MariaDB қалпына келтіру нұсқаулығы](https://mariadb.com/docs/galera-cluster/high-availability/resetting-the-quorum-cluster-bootstrap)
