(() => {
  'use strict';
  const VERSION = '0.1.0';
  const TASK_KEY = 'repost_cleaner_task_v1';
  const sleep = ms => new Promise(resolve => setTimeout(resolve, ms));
  const say = message => {
    try { window.NativeBridge?.progress(String(message)); } catch (_) {}
    const node = document.getElementById('rc-status');
    if (node) node.textContent = message;
  };
  const readTask = () => {
    try { return JSON.parse(localStorage.getItem(TASK_KEY) || 'null'); }
    catch (_) { return null; }
  };
  const saveTask = task => localStorage.setItem(TASK_KEY, JSON.stringify(task));
  const visible = el => !!el && !!(el.offsetWidth || el.offsetHeight || el.getClientRects().length);
  const label = el => (el?.getAttribute('aria-label') || el?.innerText || el?.textContent || '').replace(/\s+/g, ' ').trim();
  const clickable = () => [...document.querySelectorAll('button,[role="button"],[role="menuitem"],a')].filter(visible);
  const isRiskPage = () => /(captcha|verify to continue|unusual activity|too many requests|security check|подтвердите, что вы не робот|слишком много запросов)/i.test((document.body?.innerText || '').slice(0, 10000));
  const profileHandle = () => {
    const m = location.pathname.match(/^\/@([^/]+)/);
    return m ? decodeURIComponent(m[1]) : null;
  };
  const isOwnProfile = () => {
    if (!profileHandle()) return false;
    return clickable().some(el => /^(edit profile|редактировать профиль)$/i.test(label(el)));
  };
  const videoUrl = raw => {
    try {
      const u = new URL(raw, location.origin);
      if (!/(^|\.)tiktok\.com$/i.test(u.hostname) || !/\/video\/\d+/.test(u.pathname)) return null;
      return u.origin + u.pathname;
    } catch (_) { return null; }
  };
  const findText = regex => clickable().find(el => regex.test(label(el)));
  const selectedTab = el => el?.getAttribute('aria-selected') === 'true' ||
    el?.getAttribute('aria-current') === 'page' ||
    String(el?.className || '').toLowerCase().includes('active');

  let scanned = [];

  function panel() {
    let box = document.getElementById('repost-cleaner-panel');
    if (box) return box;
    box = document.createElement('section');
    box.id = 'repost-cleaner-panel';
    box.style.cssText = 'position:fixed;z-index:2147483647;right:10px;bottom:10px;width:min(290px,calc(100vw - 20px));max-height:34vh;overflow:auto;background:#17171d;color:#fff;border:1px solid #444;border-radius:12px;padding:10px;font:12px Arial,sans-serif;box-shadow:0 4px 18px #0008;';
    const heading = document.createElement('b');
    heading.textContent = 'Repost Cleaner';
    heading.style.cssText = 'display:block;font-size:13px;margin-bottom:6px;';
    const status = document.createElement('div');
    status.id = 'rc-status';
    status.textContent = 'Открой свой профиль → Репосты';
    status.style.cssText = 'color:#ddd;line-height:1.4;';
    const count = document.createElement('div');
    count.id = 'rc-count';
    count.style.cssText = 'color:#aaa;margin-top:5px;';
    box.append(heading, status, count);
    document.documentElement.appendChild(box);
    return box;
  }

  function showScanCount() {
    panel();
    const count = document.getElementById('rc-count');
    if (count) count.textContent = 'Найдено видео: ' + scanned.length;
  }

  function collect() {
    const items = new Map();
    document.querySelectorAll('a[href*="/video/"]').forEach(a => {
      const url = videoUrl(a.href || a.getAttribute('href'));
      if (!url || items.has(url)) return;
      const path = new URL(url).pathname;
      const author = (path.match(/\/@([^/]+)\//) || [])[1] || '';
      const card = a.closest('[data-e2e*="video"],[class*="DivItemContainer"],[class*="video-card"]') || a.parentElement;
      const caption = (card?.innerText || a.innerText || 'Видео TikTok').replace(/\s+/g, ' ').trim().slice(0, 110);
      items.set(url, {url, author: author ? '@' + decodeURIComponent(author) : '', caption});
    });
    return [...items.values()];
  }

  async function scan() {
    panel();
    if (!isOwnProfile()) {
      say('Не удалось подтвердить собственный профиль. Открой свой профиль TikTok и вкладку «Репосты».');
      return;
    }
    if (isRiskPage()) {
      say('TikTok показал проверку безопасности. Сканирование остановлено.');
      return;
    }
    const tab = findText(/^(reposts|репосты|репост)$/i);
    if (tab && !selectedTab(tab)) {
      tab.click();
      await sleep(1400);
    }
    say('Сканирую ленту репостов… Не закрывай TikTok.');
    const found = new Map();
    let stable = 0;
    for (let i = 0; i < 160; i++) {
      if (isRiskPage()) {
        say('Появилась проверка TikTok. Сканирование остановлено.');
        return;
      }
      const before = found.size;
      collect().forEach(item => found.set(item.url, item));
      stable = found.size === before ? stable + 1 : 0;
      showScanCount();
      if (stable >= 10) break;
      window.scrollTo(0, Math.max(document.body.scrollHeight, document.documentElement.scrollHeight));
      await sleep(650);
    }
    scanned = [...found.values()];
    showScanCount();
    saveTask({queue: scanned, index: 0, removed: 0, skipped: 0, running: false, paused: false});
    say('Сканирование завершено. Найдено: ' + scanned.length + '. Проверь список и нажми «Удалить».');
    if (!scanned.length) say('Репосты не найдены. Проверь, что открыта именно вкладка «Репосты».');
  }

  async function processOne() {
    let task = readTask();
    if (!task?.running || task.paused || !Array.isArray(task.queue)) return;
    if (isRiskPage()) {
      task.paused = true; saveTask(task);
      say('TikTok запросил проверку безопасности. Очередь на паузе.');
      return;
    }
    if (task.index >= task.queue.length) {
      task.running = false; saveTask(task);
      say('Готово. Убрано репостов: ' + task.removed + '.');
      return;
    }
    const item = task.queue[task.index];
    const expected = new URL(item.url).pathname;
    if (location.pathname !== expected) {
      say('Открываю видео ' + (task.index + 1) + ' из ' + task.queue.length);
      location.href = item.url;
      return;
    }

    say('Обрабатываю ' + (task.index + 1) + ' из ' + task.queue.length + '…');
    await sleep(1200);
    const share = findText(/^(share|поделиться)$/i) ||
      clickable().find(el => /share|поделиться/i.test(el.getAttribute('aria-label') || ''));
    if (!share) {
      task.paused = true; saveTask(task);
      say('Не найдена кнопка «Поделиться». Очередь на паузе — проверь интерфейс TikTok.');
      return;
    }
    share.click();
    await sleep(900);
    const removeAction = findText(/^(remove repost|remove from reposts|удалить репост|убрать из репостов|убрать репост)$/i);
    if (!removeAction) {
      task.paused = true; saveTask(task);
      say('TikTok не показал команду снятия репоста. Остановил очередь без повторных нажатий.');
      return;
    }
    removeAction.click();
    await sleep(1300);

    const shareAgain = findText(/^(share|поделиться)$/i) ||
      clickable().find(el => /share|поделиться/i.test(el.getAttribute('aria-label') || ''));
    if (!shareAgain) {
      task.paused = true; saveTask(task);
      say('Действие отправлено, но его результат не удалось проверить. Очередь на паузе.');
      return;
    }
    shareAgain.click();
    await sleep(800);
    const actionAfter = clickable().find(el => /^(repost|репост)$/i.test(label(el)));
    if (!actionAfter) {
      task.paused = true; saveTask(task);
      say('Не удалось подтвердить снятие репоста. Очередь на паузе, чтобы избежать повторного переключения.');
      return;
    }
    task.removed = (task.removed || 0) + 1;
    task.index++;
    saveTask(task);
    say('Подтверждено: ' + task.removed + ' из ' + task.queue.length + '.');
    await sleep(900);
    task = readTask();
    if (task?.running && !task.paused) {
      if (task.index >= task.queue.length) {
        task.running = false; saveTask(task);
        say('Готово. Убрано репостов: ' + task.removed + '.');
      } else {
        location.href = task.queue[task.index].url;
      }
    }
  }

  function start() {
    const task = readTask();
    if (!task?.queue?.length) {
      say('Сначала нажми «Скан» на вкладке своих репостов.');
      return;
    }
    if (!window.confirm('Начать снятие ' + task.queue.length + ' репостов? Действие нельзя отменить.')) return;
    task.running = true; task.paused = false; task.index = 0; task.removed = 0;
    saveTask(task);
    if (isRiskPage()) {
      task.paused = true; saveTask(task);
      say('TikTok показал проверку безопасности. Очередь на паузе.');
      return;
    }
    if (location.pathname !== new URL(task.queue[0].url).pathname) {
      location.href = task.queue[0].url;
    } else {
      processOne();
    }
  }

  function togglePause() {
    const task = readTask();
    if (!task?.running) { say('Нет активной очереди. Сначала нажми «Удалить».'); return; }
    task.paused = !task.paused;
    saveTask(task);
    say(task.paused ? 'Очередь на паузе.' : 'Продолжаю обработку…');
    if (!task.paused) processOne();
  }

  function stop() {
    const task = readTask();
    if (!task) return;
    task.running = false; task.paused = false; saveTask(task);
    say('Остановлено. Подтверждённо снято: ' + (task.removed || 0) + '.');
  }

  window.RepostCleaner = {version: VERSION, scan, start, togglePause, stop};
  panel();
  const task = readTask();
  if (task?.running && !task.paused && task.queue?.length) {
    const current = task.queue[task.index];
    if (current && location.pathname === new URL(current.url).pathname) {
      setTimeout(processOne, 1000);
    } else if (current) {
      task.paused = true; saveTask(task);
      say('Очередь сохранена на паузе. Нажми «Пауза/Продолжить» после возвращения на TikTok.');
    }
  } else {
    say('Открой собственный профиль → Репосты и нажми «Скан».');
  }
})();