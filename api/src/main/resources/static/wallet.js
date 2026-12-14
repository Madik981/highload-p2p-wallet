import { currentUser } from './auth.js';

const $ = id => document.getElementById(id);
const user = await currentUser();
const selectionKey = 'selected-account:' + user?.userId;
let accountId = user?.accountId;
const ownAccounts = new Set();
const reserve = 65;
const recipient = $('recipient');
const sender = $('sender');
const amount = $('amount');
const dialog = $('receipt');
const pageSize = 6;
const money = new Intl.NumberFormat('ru-RU', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
const currency = minor => money.format(minor / 100) + ' ₸';
const accountName = id => 'Счёт №' + id;
const pause = ms => new Promise(resolve => setTimeout(resolve, ms));

async function request(path, options = {}) {
  const response = await fetch(path, { cache: 'no-store', signal: AbortSignal.timeout(12000), ...options });
  if (response.status === 401 || response.status === 403) {
    location.replace('/');
    throw new Error('Session changed');
  }
  const data = await response.json();
  if (!response.ok) {
    throw Object.assign(new Error(data.detail), { status: response.status });
  }
  return data;
}

let hidden = false;
let balance;
let revision = 0;
let cursor;
function showBalance() {
  const value = $('balance');
  value.className = '';
  $('retry-balance').hidden = balance !== null;
  if (balance === null) {
    value.textContent = 'Баланс недоступен';
    value.className = 'unavailable';
  } else if (hidden) {
    value.textContent = '•••••• ₸';
  } else {
    value.textContent = balance === undefined ? '…' : currency(balance);
    if (value.textContent.length > 12) value.className = 'long';
  }
}

$('visibility').onclick = () => {
  hidden = !hidden;
  $('visibility').setAttribute('aria-pressed', String(hidden));
  $('visibility').setAttribute('aria-label', hidden ? 'Показать баланс' : 'Скрыть баланс');
  showBalance();
};

async function loadBalance(version) {
  try {
    const result = await request('/accounts/' + accountId);
    if (version === revision) balance = result.balance_minor;
  } catch {
    if (version === revision) balance = null;
  }
  showBalance();
}

function entryButton(entry) {
  const button = $('entry').content.firstElementChild.cloneNode(true);
  const incoming = entry.delta_minor > 0;
  const date = new Date(entry.created_at);
  const day = date.toDateString() === new Date().toDateString() ? 'Сегодня'
    : date.toLocaleDateString('ru-RU', { day: 'numeric', month: 'short', year: date.getFullYear() === new Date().getFullYear() ? undefined : 'numeric' });
  button.classList.toggle('incoming', incoming);
  const label = entry.sender_id === reserve ? 'Пополнение'
    : entry.original_transfer_id ? 'Возврат перевода'
    : incoming ? 'Со счёта №' + entry.sender_id : 'На счёт №' + entry.recipient_id;
  button.querySelector('b').textContent = entry.reversal_transfer_id ? label + ' · Возвращён' : label;
  button.querySelector('time').dateTime = entry.created_at;
  button.querySelector('time').textContent = day + ', ' + date.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' });
  button.querySelector('strong').textContent = (incoming ? '+' : '−') + currency(Math.abs(entry.delta_minor));
  button.onclick = () => showDetails(entry, false);
  return button;
}

async function loadHistory(version, before, expectedId) {
  const path = '/accounts/' + accountId + '/history?limit=' + (pageSize + 1) + (before ? '&before=' + before : '');
  $('more').disabled = true;
  $('message').textContent = '';
  try {
    // A follower may still be applying the debit when the receipt arrives.
    let rows = await request(path);
    for (const delay of [400, 900, 1800]) {
      if (version !== revision) return;
      if (!expectedId || rows.some(row => row.transfer_id === expectedId)) break;
      $('message').textContent = 'Обновляем историю…';
      await pause(delay);
      if (version !== revision) return;
      rows = await request(path);
    }
    if (version !== revision) return;
    const entries = $('entries');
    if (!before) entries.replaceChildren();
    const page = rows.slice(0, pageSize);
    entries.append(...page.map(entryButton));
    cursor = page.at(-1)?.id;
    $('more').hidden = rows.length <= pageSize;
    $('message').textContent = !entries.children.length ? 'Операций пока нет' : '';
    if (expectedId && !rows.some(row => row.transfer_id === expectedId)) {
      $('message').textContent = 'История обновляется с задержкой';
    }
  } catch {
    if (version === revision) $('message').textContent = 'Не удалось загрузить историю';
  } finally {
    if (version === revision) {
      $('refresh').disabled = false;
      $('more').disabled = false;
    }
  }
}

function refresh(expectedId) {
  revision++;
  $('refresh').disabled = true;
  loadBalance(revision);
  loadHistory(revision, null, expectedId);
}
$('refresh').onclick = $('retry-balance').onclick = () => refresh();
$('more').onclick = () => loadHistory(revision, cursor);
let receiptVersion = 0;
let reversing = false;
const reverseButton = $('reverse');
const reverseForm = $('reverse-form');

function showDetails(item, fresh) {
  const deposit = item.sender_id === reserve;
  const returned = item.reversal_transfer_id;
  const reversal = item.original_transfer_id;
  $('title').textContent = deposit ? (fresh ? 'Баланс пополнен' : 'Демо-пополнение')
    : returned ? 'Перевод возвращён'
    : reversal ? 'Возврат перевода'
    : fresh ? 'Перевод выполнен' : 'Детали перевода';
  $('total').textContent = currency(fresh ? item.amount_minor : Math.abs(item.delta_minor));
  $('from').textContent = deposit ? 'Демо-счёт' : accountName(item.sender_id);
  $('to').textContent = accountName(item.recipient_id);
  $('date').textContent = new Date(item.created_at).toLocaleString('ru-RU');
  const id = fresh ? item.id : item.transfer_id;
  $('reference').textContent = id;
  $('related-transfer').hidden = !returned && !reversal;
  $('related-label').textContent = returned ? 'ID возврата' : 'ID исходного перевода';
  $('related-id').textContent = returned || reversal || '';
  // A transfer between two of our accounts is reversible only from its credit entry.
  const canReverse = !fresh && item.delta_minor > 0 && item.recipient_id === accountId
    && !deposit && !returned && !reversal;
  reverseButton.hidden = !canReverse;
  const repeat = $('repeat');
  repeat.hidden = deposit || Boolean(reversal) || !ownAccounts.has(item.sender_id)
    || (!fresh && item.delta_minor > 0);
  repeat.disabled = busy || Boolean(pending);
  repeat.onclick = () => {
    if (busy || pending) return;
    const minor = fresh ? item.amount_minor : Math.abs(item.delta_minor);
    sender.value = String(item.sender_id);
    updateRecipients();
    recipient.value = String(item.recipient_id);
    amount.value = Math.floor(minor / 100) + ',' + String(minor % 100).padStart(2, '0');
    $('error').textContent = '';
    dialog.close();
    amount.focus();
  };
  reverseForm.hidden = true;
  $('reverse-error').textContent = '';
  reverseButton.onclick = () => {
    if (!canReverse) return;
    $('reverse-summary').textContent = 'Вернуть ' + $('total').textContent + ' со счёта №'
      + item.recipient_id + ' на счёт №' + item.sender_id + '?';
    reverseButton.hidden = true;
    reverseForm.hidden = false;
    $('confirm-reverse').focus();
  };
  reverseForm.onsubmit = event => {
    event.preventDefault();
    if (canReverse) reverseTransfer(id);
  };
  $('cancel-reverse').onclick = () => {
    if (!canReverse) return;
    reverseForm.hidden = true;
    $('reverse-error').textContent = '';
    reverseButton.hidden = false;
    reverseButton.focus();
  };
  $('review').hidden = $('flag').hidden = true;
  if (!dialog.open) dialog.showModal();
  loadNotice(id, ++receiptVersion);
}
$('dismiss').onclick = () => dialog.close();
dialog.onclose = () => receiptVersion++;
dialog.oncancel = event => { if (reversing) event.preventDefault(); };

async function reverseTransfer(id) {
  if (reversing) return;
  reversing = true;
  $('dismiss').disabled = $('confirm-reverse').disabled = $('cancel-reverse').disabled = true;
  $('reverse-error').textContent = '';
  try {
    const receipt = await request('/transfers/' + id + '/reverse', { method: 'POST' });
    showDetails({ ...receipt, original_transfer_id: id }, true);
    refresh(receipt.id);
  } catch (failure) {
    $('reverse-error').textContent = failure.status === 409 ? 'Недостаточно средств на счёте для возврата'
      : [404, 422].includes(failure.status) ? 'Этот перевод недоступен для возврата'
      : 'Нет подтверждения возврата. Повторите запрос.';
  } finally {
    reversing = false;
    $('dismiss').disabled = $('confirm-reverse').disabled = $('cancel-reverse').disabled = false;
    (reverseForm.hidden ? $('dismiss') : $('confirm-reverse')).focus();
  }
}

function showReview(state, reason) {
  const labels = {
    PENDING: 'Проверяется',
    PASSED: 'Проверка пройдена',
    SUSPICIOUS: 'Подозрительная операция',
    DELAYED: 'Результат задерживается'
  };
  const frequent = reason === 'HIGH_FREQUENCY';
  $('review').hidden = $('flag').hidden = false;
  $('flag').dataset.state = state;
  $('review-status').textContent = labels[state];
  $('review-reason').textContent = frequent ? 'Частые переводы за минуту' : '';
  $('review-reason').hidden = !frequent;
}

async function loadNotice(id, version) {
  const notice = $('notice');
  notice.textContent = 'Ожидается';
  notice.className = '';
  const started = Date.now();
  let delivered = false;
  let pendingReview = false;
  for (let i = 0; version === receiptVersion; i++) {
    try {
      const result = await request('/transfers/' + id + '/notification');
      if (version !== receiptVersion) return;
      pendingReview = result.review_status === 'PENDING';
      if (result.transfer_id === id) {
        delivered = true;
        notice.textContent = 'Доставлено';
        notice.className = 'delivered';
        if (result.review_status === 'PASSED' || result.review_status === 'SUSPICIOUS') {
          showReview(result.review_status, result.review_reason);
          return;
        }
      } else if (!delivered) {
        notice.textContent = 'Ожидается';
      }
    } catch {
      if (version !== receiptVersion) return;
      if (!delivered) notice.textContent = 'Статус недоступен';
    }
    const delayed = Date.now() - started >= 15000;
    if (pendingReview) showReview(delayed ? 'DELAYED' : 'PENDING');
    await pause(delayed ? 10000 : i < 4 ? 500 : 2000);
  }
}

// Parse the two decimal digits separately so the API receives integer tiyn.
function parseAmount(input) {
  const match = /^(\d+)(?:[.,](\d{1,2}))?$/.exec(input.trim());
  if (!match) return null;
  const minor = Number(match[1]) * 100 + Number((match[2] || '').padEnd(2, '0'));
  return Number.isSafeInteger(minor) && minor > 0 ? minor : null;
}

const accountDialog = $('account-dialog');
$('open-account').onclick = () => accountDialog.showModal();
$('cancel-account').onclick = () => accountDialog.close();
accountDialog.oncancel = event => { if (busy) event.preventDefault(); };

const funding = $('funding');
const depositAmount = $('deposit-amount');
let storageKey;
let pending;
let busy = false;

$('fund').onclick = () => funding.showModal();
$('cancel').onclick = () => funding.close();
for (const preset of document.querySelectorAll('.presets button')) {
  preset.onclick = () => { depositAmount.value = preset.value; };
}
funding.oncancel = event => { if (busy) event.preventDefault(); };

function setFormState(sending) {
  busy = sending;
  $('source').disabled = busy || Boolean(pending);
  $('cancel-account').disabled = busy;
  $('open-account').disabled = $('create').disabled = busy || Boolean(pending);
  const deposit = pending?.deposit;
  sender.disabled = recipient.disabled = amount.disabled = depositAmount.disabled = Boolean(pending);
  for (const preset of document.querySelectorAll('.presets button')) preset.disabled = Boolean(pending);
  $('logout').disabled = $('cancel').disabled = busy;
  $('fund').disabled = busy || Boolean(pending && !deposit);
  $('submit').disabled = busy || Boolean(deposit);
  $('confirm').disabled = busy;
  const label = busy ? 'Отправляем…' : 'Повторить запрос';
  $('submit').querySelector('span').textContent = pending && !deposit ? label : 'Перевести';
  $('confirm').querySelector('span').textContent = deposit ? label : 'Пополнить';
  $('fund').lastChild.textContent = deposit ? 'Повторить пополнение' : 'Пополнить';
}

async function submit(event) {
  event.preventDefault();
  const deposit = event.target === $('deposit');
  if (busy || (pending && pending.deposit !== deposit)) return;
  const error = $(deposit ? 'fund-error' : 'error');
  error.textContent = '';
  if (!pending) {
    const minor = parseAmount(deposit ? depositAmount.value : amount.value);
    const to = Number(recipient.value);
    const from = Number(sender.value);
    if (!deposit && (!/^\d+$/.test(recipient.value) || !to || to === from || to === reserve)) {
      error.textContent = to === from ? 'Выберите другой счёт' : 'Проверьте номер счёта';
      recipient.focus();
      return;
    }
    if (!minor || (deposit && minor > 10_000_000)) {
      error.textContent = deposit ? 'Введите сумму от 0,01 до 100 000 ₸' : 'Введите сумму от 0,01 ₸ с точностью до тиына';
      (deposit ? depositAmount : amount).focus();
      return;
    }
    const body = deposit ? { amount_minor: minor } : { sender_id: from, recipient_id: to, amount_minor: minor };
    pending = { deposit, key: crypto.randomUUID(), body };
    sessionStorage.setItem(storageKey, JSON.stringify(pending));
  }
  setFormState(true);
  let receipt;
  try {
    receipt = await request(deposit ? '/accounts/' + accountId + '/top-ups' : '/transfers', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': pending.key },
      body: JSON.stringify(pending.body)
    });
    if (receipt.id !== pending.key) throw new Error('Unexpected receipt');
  } catch (failure) {
    if (![400, 404, 409, 422].includes(failure.status)) {
      error.textContent = 'Нет подтверждения. Повторите запрос.';
      setFormState(false);
      return;
    }
    error.textContent = failure.status === 409
      ? (failure.message === 'Insufficient funds' ? 'Недостаточно средств' : 'Ключ операции уже использован')
      : failure.status === 404 ? 'Счёт не найден' : 'Проверьте введённые данные';
  }
  sessionStorage.removeItem(storageKey);
  pending = null;
  setFormState(false);
  if (receipt) {
    if (deposit) {
      funding.close();
      depositAmount.value = '';
      $('error').textContent = '';
    } else {
      amount.value = recipient.value = '';
    }
    showDetails(receipt, true);
    refresh([receipt.sender_id, receipt.recipient_id].includes(accountId) ? receipt.id : undefined);
  }
}

function selectAccount(id) {
  sessionStorage.setItem(selectionKey, String(id));
  location.reload();
}

function updateRecipients() {
  $('own-recipients').replaceChildren(...Array.from(sender.options)
    .filter(option => option.value !== sender.value)
    .map(option => new Option(option.text, option.value)));
}

async function startWallet() {
  const openingKey = 'opening:' + user.userId;
  const list = await request('/accounts');
  const selected = Number(sessionStorage.getItem(selectionKey));
  if (list.some(account => account.id === selected)) accountId = selected;
  for (const account of list) {
    ownAccounts.add(account.id);
    const label = account.name + ' · №' + account.id;
    $('source').add(new Option(label, account.id, false, account.id === accountId));
    if (account.id === accountId) $('source').title = label;
    sender.add(new Option(label, account.id, false, account.id === accountId));
  }
  $('number').textContent = accountName(accountId);
  $('source').onchange = () => selectAccount(Number($('source').value));
  storageKey = 'pending:' + accountId;
  pending = JSON.parse(sessionStorage.getItem(storageKey));

  const opening = JSON.parse(sessionStorage.getItem(openingKey));
  if (opening && !pending) {
    accountDialog.showModal();
    $('account-name').value = opening.name;
    $('create-error').textContent = 'Повторите запрос, чтобы получить номер счёта.';
  }
  $('create-account').onsubmit = async event => {
    event.preventDefault();
    const name = $('account-name').value.trim();
    if (!name || busy || pending) return;
    let attempt = JSON.parse(sessionStorage.getItem(openingKey));
    if (attempt?.name !== name) attempt = { name, key: crypto.randomUUID() };
    sessionStorage.setItem(openingKey, JSON.stringify(attempt));
    setFormState(true);
    $('account-name').disabled = true;
    try {
      const account = await request('/accounts', {
        method: 'POST', headers: { 'Content-Type': 'application/json', 'Idempotency-Key': attempt.key },
        body: JSON.stringify({ name })
      });
      sessionStorage.removeItem(openingKey);
      selectAccount(account.id);
    } catch {
      $('create-error').textContent = 'Не удалось подтвердить открытие счёта. Повторите запрос.';
      $('account-name').disabled = false;
      setFormState(false);
    }
  };
  $('transfer').onsubmit = $('deposit').onsubmit = submit;
  if (pending) {
    const { deposit, body } = pending;
    if (deposit) funding.showModal();
    else {
      sender.value = String(body.sender_id);
      recipient.value = body.recipient_id;
    }
    (deposit ? depositAmount : amount).value = (body.amount_minor / 100).toFixed(2).replace('.', ',');
    $(deposit ? 'fund-error' : 'error').textContent = 'Нет подтверждения. Повторите запрос.';
  }
  setFormState(false);
  sender.onchange = updateRecipients;
  updateRecipients();
  refresh();
}

if (user) {
  try {
    await startWallet();
  } catch {
    $('accounts-error').textContent = 'Не удалось загрузить счета. Обновите страницу.';
    $('source').disabled = $('open-account').disabled = $('submit').disabled = $('fund').disabled = true;
  }
}
