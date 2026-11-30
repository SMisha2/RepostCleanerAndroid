(() => {
  'use strict';

  const VERSION = '0.2.0';
  const TASK_KEY = 'repost_cleaner_task_v2';
  const LEGACY_KEY = 'repost_cleaner_task_v1';
  const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
  let message = 'Открой свой профиль TikTok → Репосты.';
  let busy = false;

  const say = text => { message = String(text || ''); };
  const safeRead = key => {
    try { return JSON.parse(localStorage.getItem(key) || 'null'); }
    catch (_) { return null; }
  };
  const readTask = () => {
    const current = safeRead(TASK_KEY);
    if (current && Array.isArray(current.queue)) return current;
    const old = safeRead(LEGACY_KEY);
    if (old && Array.isArray(old.queue)) {
      const migrated = {
        version: 2, owner: old.owner || null, queue: old.queue,
        index: Math.min(Number(old.index) || 0, old.queue.length),
        removed: Number(old.removed) || 0, running: false, paused: true,
        session: null
      };
      saveTask(migrated);
      localStorage.removeItem(LEGACY_KEY);
      return migrated;
    }
    return null;
  };
  const saveTask = task => {
    try { localStorage.setItem(TASK_KEY, JSON.stringify(task)); }
    catch (_) { say('Не удалось сохранить очередь на телефоне. Освободи место в браузере и повтори сканирование.'); }
  };
  const visible = el => !!el && !!(el.offsetWidth || el.offsetHeight || el.getClientRects().length);
  const clean = text => String(text || '').replace(/\s+/g, ' ').trim();
  const label = el => clean(el?.getAttribute('aria-label') || el?.innerText || el?.textContent || '');
  const controls = () => [...document.querySelectorAll('button,[role="button"],[role="menuitem"],a')].filter(visible);
  const exact = regex => controls().find(el => regex.test(label(el)));
  const onRiskScreen = () =>
    /(captcha|verify to continue|unusual activity|too many requests|security check|подтвердите, что вы не робот|слишком много запросов|проверка безопасности)/i
      .test((document.body?.innerText || '').slice(0, 12000));

  function ownHandle() {
    const match = location.pathname.match(/^\/@([^/]+)\/?$/);
    return match ? decodeURIComponent(match[1]) : null;
  }

  function isOwnProfile() {
    if (!ownHandle()) return false;
    return controls().some(el => /^(edit profile|редактировать профиль)$/i.test(label(el)));
  }

  function repostTabState() {
    const candidates = controls().filter(el => /^(reposts|репосты)$/i.test(label(el)));
    if (!candidates.length) return 'missing';
    const selected = candidates.some(el => {
      const aria = el.getAttribute('aria-selected') === 'true' ||
        el.getAttribute('aria-current') === 'page' ||
        el.getAttribute('data-active') === 'true' ||
        el.getAttribute('aria-pressed') === 'true';
      const cls = String(el.className || '');
      return aria || /(^|\s)(active|selected|is-active)(\s|$)/i.test(cls);
    });
    return selected ? 'selected' : 'not-selected';
  }

  function canonicalVideo(raw) {
    try {
      const url = new URL(raw, location.origin);
      const host = url.hostname.toLowerCase();
      if (!(host === 'tiktok.com' || host.endsWith('.tiktok.com'))) return null;
      if (!/^\/@[^/]+\/video\/\d+\/?$/.test(url.pathname)) return null;
      return 'https://www.tiktok.com' + url.pathname.replace(/\/$/, '');
    } catch (_) { return null; }
  }

  function collectVisibleVideos() {
    const root = document.querySelector('main') || document.querySelector('[data-e2e="user-post-item-list"]');
    if (!root) return [];
    const items = new Map();
    root.querySelectorAll('a[href*="/video/"]').forEach(anchor => {
      const url = canonicalVideo(anchor.href || anchor.getAttribute('href'));
      if (!url || items.has(url)) return;
      const match = new URL(url).pathname.match(/^\/@([^/]+)\/video\/(\d+)/);
      if (!match) return;
      const card = anchor.closest('[data-e2e*="video"],[data-e2e*="user-post"],[class*="DivItemContainer"],[class*="video-card"]') || anchor;
      const caption = clean(card.innerText || anchor.getAttribute('aria-label') || 'Видео TikTok').slice(0, 100);
      items.set(url, {
        url,
        author: '@' + decodeURIComponent(match[1]),
        videoId: match[2],
        caption
      });
    });
    return [...items.values()];
  }

  function findScrollContainer() {
    const candidates = [document.scrollingElement, ...document.querySelectorAll('main, [data-e2e*="list"], [class*="scroll"]')].filter(Boolean);
    let best = document.scrollingElement || document.documentElement;
    let bestScore = -1;
    for (const el of candidates) {
      const style = getComputedStyle(el);
      const scrollable = el.scrollHeight > el.clientHeight + 120 &&
        /(auto|scroll)/.test(style.overflowY || '');
      if (!scrollable) continue;
      const score = Math.min(el.scrollHeight - el.clientHeight, 1000000);
      if (score > bestScore) { best = el; bestScore = score; }
    }
    return best;
  }

  function currentTask(session) {
    const task = readTask();
    return !!task && task.running === true && task.paused !== true &&
      (!session || task.session === session);
  }

  function reportState() {
    const task = readTask();
    return JSON.stringify({
      version: VERSION,
      message,
      total: task?.queue?.length || 0,
      removed: task?.removed || 0,
      index: task?.index || 0,
      running: !!task?.running,
      paused: !!task?.paused,
      scanned: task?.queue?.length || 0
    });
  }

  async function scan() {
    if (!isOwnProfile()) {
      say('Для безопасности открой свой профиль. Должна быть видна кнопка «Редактировать профиль».');
      return;
    }
    if (onRiskScreen()) {
      say('TikTok показал проверку безопасности. Сканирование не запущено.');
      return;
    }
    const tabState = repostTabState();
    if (tabState !== 'selected') {
      say(tabState === 'missing'
        ? 'Не вижу вкладку «Репосты». Открой свой профиль и убедись, что вкладка доступна.'
        : 'Сначала вручную выбери вкладку «Репосты», затем нажми «Сканировать» ещё раз.');
      return;
    }

    say('Сканирую репосты. Не закрывай TikTok и не переключай вкладки…');
    const found = new Map();
    const scroller = findScrollContainer();
    let stableAtBottom = 0;
    let lastSize = 0;

    for (let step = 0; step < 240; step++) {
      if (onRiskScreen()) {
        say('Появилась проверка TikTok. Сканирование остановлено.');
        return;
      }
      if (!isOwnProfile() || repostTabState() !== 'selected') {
        say('Страница изменилась во время сканирования. Очередь не сохранена.');
        return;
      }

      collectVisibleVideos().forEach(item => found.set(item.url, item));
      if (found.size !== lastSize) {
        lastSize = found.size;
        say('Найдено видео: ' + found.size + '. Продолжаю сканирование…');
      }

      const before = scroller.scrollTop;
      const max = Math.max(0, scroller.scrollHeight - scroller.clientHeight);
      if (before >= max - 3) stableAtBottom++;
      else stableAtBottom = 0;

      if (stableAtBottom >= 5) break;

      const stepSize = Math.max(420, Math.floor(scroller.clientHeight * 0.78));
      if (scroller === document.scrollingElement || scroller === document.documentElement) {
        window.scrollBy(0, stepSize);
      } else {
        scroller.scrollBy(0, stepSize);
      }
      await wait(650);
    }

    const queue = [...found.values()];
    if (!queue.length) {
      say('Не нашёл видео в этой вкладке. TikTok мог изменить разметку — ничего не удалено.');
      return;
    }

    saveTask({
      version: 2,
      owner: ownHandle(),
      queue,
      index: 0,
      removed: 0,
      running: false,
      paused: false,
      session: null
    });
    say('Сканирование завершено: найдено ' + queue.length + ' видео. Нажми «Начать» после проверки профиля.');
  }

  async function processOne(session) {
    if (busy || !currentTask(session)) return;
    busy = true;
    try {
      let task = readTask();
      if (!task || !Array.isArray(task.queue) || !currentTask(session)) return;

      if (onRiskScreen()) {
        task.paused = true; saveTask(task);
        say('TikTok запросил проверку безопасности. Очередь остановлена на паузе.');
        return;
      }

      if (task.index >= task.queue.length) {
        task.running = false; task.paused = false; saveTask(task);
        say('Готово. Подтверждено снятие ' + task.removed + ' репостов.');
        return;
      }

      const item = task.queue[task.index];
      const expectedPath = new URL(item.url).pathname;
      if (!item || !canonicalVideo(item.url)) {
        task.paused = true; saveTask(task);
        say('В очереди обнаружена некорректная ссылка. Работа остановлена.');
        return;
      }
      if (location.pathname.replace(/\/$/, '') !== expectedPath) {
        say('Открываю видео ' + (task.index + 1) + ' из ' + task.queue.length + '…');
        location.href = item.url;
        return;
      }

      say('Проверяю видео ' + (task.index + 1) + ' из ' + task.queue.length + '…');
      await wait(1100);
      if (!currentTask(session) || onRiskScreen()) return;

      const share = exact(/^(share|поделиться)$/i);
      if (!share) {
        task = readTask(); if (task) { task.paused = true; saveTask(task); }
        say('Не удалось однозначно найти «Поделиться». Очередь на паузе — ничего не нажато.');
        return;
      }

      share.click();
      await wait(750);
      if (!currentTask(session) || onRiskScreen()) return;

      const removeAction = exact(/^(remove repost|remove from reposts|удалить репост|убрать из репостов|убрать репост)$/i);
      if (!removeAction) {
        task = readTask(); if (task) { task.paused = true; saveTask(task); }
        say('Не нашёл точную команду «Удалить репост». Вероятно, видео уже не репостнуто или меню изменилось. Остановил очередь.');
        return;
      }

      if (!currentTask(session)) return;
      removeAction.click();
      await wait(1200);
      if (!currentTask(session) || onRiskScreen()) return;

      const shareAfter = exact(/^(share|поделиться)$/i);
      if (!shareAfter) {
        task = readTask(); if (task) { task.paused = true; saveTask(task); }
        say('Не удалось повторно открыть меню для проверки результата. Очередь на паузе.');
        return;
      }
      shareAfter.click();
      await wait(700);
      if (!currentTask(session) || onRiskScreen()) return;

      const repostOption = exact(/^(repost|репост)$/i);
      const removeOptionStillThere = exact(/^(remove repost|remove from reposts|удалить репост|убрать из репостов|убрать репост)$/i);

      if (!repostOption || removeOptionStillThere) {
        task = readTask(); if (task) { task.paused = true; saveTask(task); }
        say('TikTok не подтвердил снятие репоста. Не считаю его удалённым и ставлю очередь на паузу.');
        return;
      }

      task = readTask();
      if (!task || task.session !== session || !task.running || task.paused) return;
      task.removed = (task.removed || 0) + 1;
      task.index = (task.index || 0) + 1;
      saveTask(task);
      say('Подтверждено: ' + task.removed + ' из ' + task.queue.length + '.');

      if (task.index >= task.queue.length) {
        task.running = false; task.paused = false; saveTask(task);
        say('Готово. Подтверждено снятие ' + task.removed + ' репостов.');
      } else {
        await wait(450);
        if (!currentTask(session)) return;
        location.href = task.queue[task.index].url;
      }
    } catch (error) {
      const task = readTask();
      if (task) { task.paused = true; saveTask(task); }
      say('Произошла ошибка. Очередь поставлена на паузу: ' + (error?.message || 'неизвестная ошибка'));
    } finally {
      busy = false;
    }
  }

  function start() {
    let task = readTask();
    if (!task?.queue?.length) {
      say('Сначала просканируй вкладку «Репосты» своего профиля.');
      return;
    }
    if (!isOwnProfile() && location.pathname !== new URL(task.queue[task.index || 0]?.url || location.href).pathname) {
      say('Вернись в приложение и проверь профиль перед запуском.');
      return;
    }
    if (task.running && !task.paused) {
      say('Очистка уже выполняется.');
      return;
    }
    if (task.index >= task.queue.length) {
      task.index = 0;
      task.removed = 0;
    }
    task.session = Date.now().toString(36) + Math.random().toString(36).slice(2, 8);
    task.running = true;
    task.paused = false;
    saveTask(task);
    say('Очистка запущена. Буду проверять результат каждого снятия.');
    const current = task.queue[task.index];
    if (location.pathname.replace(/\/$/, '') !== new URL(current.url).pathname) {
      location.href = current.url;
    } else {
      processOne(task.session);
    }
  }

  function togglePause() {
    const task = readTask();
    if (!task?.running) {
      say('Активной очереди нет. Сначала выполни сканирование и нажми «Начать».');
      return;
    }
    task.paused = !task.paused;
    saveTask(task);
    if (task.paused) {
      say('Очередь на паузе. Прогресс сохранён.');
      return;
    }
    say('Продолжаю с видео ' + (task.index + 1) + '…');
    const current = task.queue[task.index];
    if (current && location.pathname.replace(/\/$/, '') !== new URL(current.url).pathname) {
      location.href = current.url;
    } else {
      processOne(task.session);
    }
  }

  function stop() {
    const task = readTask();
    if (!task) { say('Очередь отсутствует.'); return; }
    task.running = false;
    task.paused = true;
    task.session = null;
    saveTask(task);
    say('Остановлено. Подтверждённо снято: ' + (task.removed || 0) + '. Прогресс сохранён.');
  }

  window.RepostCleaner = {
    version: VERSION,
    scan,
    start,
    togglePause,
    stop,
    getState: reportState
  };

  const task = readTask();
  if (task?.running && !task.paused && task.queue?.length) {
    const item = task.queue[task.index];
    if (item && location.pathname.replace(/\/$/, '') === new URL(item.url).pathname) {
      say('Продолжаю очередь после перехода на следующее видео…');
      setTimeout(() => processOne(task.session), 900);
    } else if (item) {
      task.paused = true;
      saveTask(task);
      say('Очередь сохранена на паузе: открыта другая страница.');
    }
  } else {
    say('Открой свой профиль → Репосты и нажми «Сканировать».');
  }
})();