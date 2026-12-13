const $ = id => document.getElementById(id);
let register = false;

// Other tabs share the same session cookie. Discard the previous wallet on account changes.
const changes = new BroadcastChannel('wallet-session');
changes.onmessage = () => location.replace('/');
function changed() {
  changes.postMessage('changed');
  location.replace('/');
}

function setMode(create) {
  register = create;
  $('login-tab').setAttribute('aria-pressed', String(!create));
  $('register-tab').setAttribute('aria-pressed', String(create));
  $('login').placeholder = create ? 'От 3 символов' : 'Введите логин';
  $('password').placeholder = create ? 'От 8 символов' : 'Введите пароль';
  $('password').autocomplete = create ? 'new-password' : 'current-password';
  $('auth-error').textContent = '';
  $('sign').textContent = create ? 'Создать счёт' : 'Войти';
}
$('login-tab').onclick = () => setMode(false);
$('register-tab').onclick = () => setMode(true);
$('reveal').onclick = () => {
  const show = $('password').type === 'password';
  $('password').type = show ? 'text' : 'password';
  $('reveal').setAttribute('aria-label', show ? 'Скрыть пароль' : 'Показать пароль');
  $('reveal').setAttribute('aria-pressed', String(show));
};

function post(path, body) {
  return fetch('/auth/' + path, {
    method: 'POST', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body), signal: AbortSignal.timeout(12000)
  });
}

$('credentials').onsubmit = async event => {
  event.preventDefault();
  const login = $('login').value.trim();
  const password = $('password').value;
  const error = $('auth-error');
  if (!/^[\p{L}0-9_]{3,32}$/u.test(login)) {
    error.textContent = 'Логин от 3 до 32 символов. Используйте буквы, цифры или _.';
    return;
  }
  if (!password.trim() || password.length < 8 || new TextEncoder().encode(password).length > 72) {
    error.textContent = 'Пароль должен содержать от 8 символов и занимать до 72 байт.';
    return;
  }
  error.textContent = '';
  $('sign').disabled = $('login-tab').disabled = $('register-tab').disabled = true;
  try {
    const response = await post(register ? 'register' : 'login', { login, password });
    if (response.ok) return changed();
    error.textContent = ({
      401: 'Неверный логин или пароль',
      409: 'Этот логин уже занят',
      422: 'Проверьте логин и пароль'
    })[response.status] || 'Не удалось выполнить запрос. Попробуйте ещё раз.';
  } catch {
    error.textContent = 'Нет связи с сервером. Попробуйте ещё раз.';
  } finally {
    $('sign').disabled = $('login-tab').disabled = $('register-tab').disabled = false;
  }
};

$('logout').onclick = async () => {
  try {
    const response = await post('logout', {});
    if (response.ok) return changed();
  } catch { /* The current session may still be valid. */ }
  $('error').textContent = 'Не удалось выйти. Попробуйте ещё раз.';
};

export async function currentUser() {
  try {
    const response = await fetch('/auth/me', { cache: 'no-store', signal: AbortSignal.timeout(8000) });
    if (response.ok) {
      const user = await response.json();
      $('name').textContent = user.login;
      $('number').textContent = 'Счёт №' + user.accountId;
      document.querySelector('header').hidden = false;
      document.querySelector('main').hidden = false;
      return user;
    }
    if (response.status !== 401) throw new Error();
  } catch {
    $('auth-error').textContent = 'Сервер временно недоступен';
  }
  $('access').hidden = false;
  return null;
}
