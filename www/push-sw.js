/* Service Worker extension for Double Timer push & background actions */

self.addEventListener('install', () => {
  self.skipWaiting();
});

self.addEventListener('activate', (event) => {
  event.waitUntil(self.clients.claim());
});

const IDB_NAME = 'double-timer-db';
const IDB_STORE = 'state';
const IDB_KEY = 'current';
const CLIENT_ID_KEY = 'clientId';
const IDB_PREFS_KEY = 'prefs';

function durationForLevel(level) {
  return level <= 1 ? 120 : (level - 1) * 300;
}

function addBreakCount(counts, mins) {
  const base = counts && typeof counts === 'object' ? { m5: 0, m10: 0, m15: 0, ...counts } : { m5: 0, m10: 0, m15: 0 };
  if (mins === 5) base.m5 += 1;
  else if (mins === 10) base.m10 += 1;
  else if (mins === 15) base.m15 += 1;
  return base;
}

function openDb() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open(IDB_NAME, 1);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains(IDB_STORE)) {
        db.createObjectStore(IDB_STORE);
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

async function idbGet(key) {
  try {
    const db = await openDb();
    return await new Promise((resolve) => {
      const tx = db.transaction(IDB_STORE, 'readonly');
      const req = tx.objectStore(IDB_STORE).get(key);
      req.onsuccess = () => resolve(req.result ?? null);
      req.onerror = () => resolve(null);
    });
  } catch {
    return null;
  }
}

async function idbSet(key, value) {
  try {
    const db = await openDb();
    await new Promise((resolve) => {
      const tx = db.transaction(IDB_STORE, 'readwrite');
      tx.objectStore(IDB_STORE).put(value, key);
      tx.oncomplete = () => resolve();
      tx.onerror = () => resolve();
    });
  } catch {
    // ignore storage errors inside SW
  }
}

self.addEventListener('push', (event) => {
  let payload = {};
  if (event.data) {
    try {
      payload = event.data.json();
    } catch {
      payload = { title: 'Double Timer', body: event.data.text() };
    }
  }

  const title = payload.title || 'Double Timer';
  const kind = payload.kind || 'info';
  const isPrompt = kind === 'level_complete';
  const actions = Array.isArray(payload.actions) ? payload.actions : [];

  event.waitUntil(
    (async () => {
      const prefs = await idbGet(IDB_PREFS_KEY);
      const vibrateEnabled =
        payload.vibrateEnabled !== false && (!prefs || prefs.vibrateEnabled !== false);

      let vibratePattern;
      if (vibrateEnabled) {
        if (Array.isArray(payload.vibrate) && payload.vibrate.length > 0) {
          vibratePattern = payload.vibrate;
        } else if (kind === 'level_complete') {
          vibratePattern = [300, 120, 300, 120, 420];
        } else if (kind === 'prompt_expired') {
          vibratePattern = [400, 150, 400];
        } else if (kind === 'test') {
          vibratePattern = [200, 100, 200];
        } else {
          vibratePattern = [180, 80, 180];
        }
      }

      const options = {
        body: payload.body || '',
        icon: '/pwa-192x192.png',
        badge: '/pwa-192x192.png',
        tag: payload.tag || 'double-timer-alert',
        renotify: true,
        requireInteraction: Boolean(payload.requireInteraction ?? isPrompt),
        ...(vibratePattern ? { vibrate: vibratePattern } : {}),
        data: {
          kind,
          level: payload.level,
          nextLevel: payload.nextLevel,
          promptDeadlineMs: payload.promptDeadlineMs,
          url: '/',
        },
        actions,
      };

      await self.registration.showNotification(title, options);
    })()
  );
});

self.addEventListener('notificationclick', (event) => {
  const action = event.action || 'open';
  const data = event.notification.data || {};
  event.notification.close();

  event.waitUntil(
    (async () => {
      const clientList = await self.clients.matchAll({
        type: 'window',
        includeUncontrolled: true,
      });

      if (action === 'continue' && data.nextLevel) {
        const nextLevel = Number(data.nextLevel);
        const nextDuration = durationForLevel(nextLevel);
        const nextDeadline = Date.now() + nextDuration * 1000;

        const saved = (await idbGet(IDB_KEY)) || {};
        const clientId = await idbGet(CLIENT_ID_KEY);
        const wasBreak = saved.mode === 'break';
        const prevDur = Number(saved.duration) || durationForLevel(Number(data.level) || 1);
        const prevBreakMins = Number(saved.activeBreakMinutes) || Math.round(prevDur / 60);

        await idbSet(IDB_KEY, {
          ...saved,
          level: nextLevel,
          mode: 'level',
          activeBreakMinutes: null,
          duration: nextDuration,
          remaining: nextDuration,
          deadline: nextDeadline,
          promptDeadline: 0,
          promptRemaining: 15,
          phase: 'running',
          completedLevels: (Number(saved.completedLevels) || 0) + (saved.phase === 'running' && !wasBreak ? 1 : 0),
          totalCompletedSeconds: (Number(saved.totalCompletedSeconds) || 0) + (saved.phase === 'running' && !wasBreak ? prevDur : 0),
          breaksTaken: (Number(saved.breaksTaken) || 0) + (saved.phase === 'running' && wasBreak ? 1 : 0),
          totalBreakSeconds: (Number(saved.totalBreakSeconds) || 0) + (saved.phase === 'running' && wasBreak ? prevDur : 0),
          breakCounts: saved.phase === 'running' && wasBreak ? addBreakCount(saved.breakCounts, prevBreakMins) : (saved.breakCounts || { m5: 0, m10: 0, m15: 0 }),
          highestLevel: Math.max(saved.highestLevel || nextLevel, nextLevel),
          statusMessage: `Level ${nextLevel} started`,
          updatedAt: Date.now(),
        });

        if (clientId) {
          const prefs = await idbGet(IDB_PREFS_KEY);
          fetch('/api/push/schedule', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
              clientId,
              level: nextLevel,
              levelDeadlineMs: nextDeadline,
              promptWindowSec: 15,
              mode: 'level',
              breakMinutes: null,
              vibrateEnabled: !prefs || prefs.vibrateEnabled !== false,
            }),
          }).catch(() => {});
        }

        if (clientList.length > 0) {
          for (const client of clientList) {
            client.postMessage({
              type: 'DOUBLE_TIMER_ACTION',
              action: 'continue',
              level: nextLevel,
              deadline: nextDeadline,
            });
          }
          await clientList[0].focus();
          return;
        }
        await self.clients.openWindow(`/?action=continue&level=${nextLevel}`);
        return;
      }

      if (action === 'break_5') {
        const minutes = 5;
        const breakDur = minutes * 60;
        const nextDeadline = Date.now() + breakDur * 1000;
        const saved = (await idbGet(IDB_KEY)) || {};
        const clientId = await idbGet(CLIENT_ID_KEY);
        const level = Number(data.level) || Number(saved.level) || 1;
        const wasBreak = saved.mode === 'break';
        const prevDur = Number(saved.duration) || durationForLevel(level);
        const prevBreakMins = Number(saved.activeBreakMinutes) || Math.round(prevDur / 60);

        await idbSet(IDB_KEY, {
          ...saved,
          level,
          mode: 'break',
          activeBreakMinutes: minutes,
          duration: breakDur,
          remaining: breakDur,
          deadline: nextDeadline,
          promptDeadline: 0,
          promptRemaining: 15,
          phase: 'running',
          completedLevels: (Number(saved.completedLevels) || 0) + (saved.phase === 'running' && !wasBreak ? 1 : 0),
          totalCompletedSeconds: (Number(saved.totalCompletedSeconds) || 0) + (saved.phase === 'running' && !wasBreak ? prevDur : 0),
          breaksTaken: (Number(saved.breaksTaken) || 0) + (saved.phase === 'running' && wasBreak ? 1 : 0),
          totalBreakSeconds: (Number(saved.totalBreakSeconds) || 0) + (saved.phase === 'running' && wasBreak ? prevDur : 0),
          breakCounts: saved.phase === 'running' && wasBreak ? addBreakCount(saved.breakCounts, prevBreakMins) : (saved.breakCounts || { m5: 0, m10: 0, m15: 0 }),
          statusMessage: `${minutes} min break in progress`,
          updatedAt: Date.now(),
        });

        if (clientId) {
          const prefs = await idbGet(IDB_PREFS_KEY);
          fetch('/api/push/schedule', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
              clientId,
              level,
              levelDeadlineMs: nextDeadline,
              promptWindowSec: 15,
              mode: 'break',
              breakMinutes: minutes,
              vibrateEnabled: !prefs || prefs.vibrateEnabled !== false,
            }),
          }).catch(() => {});
        }

        if (clientList.length > 0) {
          for (const client of clientList) {
            client.postMessage({
              type: 'DOUBLE_TIMER_ACTION',
              action: 'break',
              minutes,
              deadline: nextDeadline,
            });
          }
          await clientList[0].focus();
          return;
        }
        await self.clients.openWindow(`/?action=break&minutes=${minutes}`);
        return;
      }

      if (action === 'pause') {
        const saved = (await idbGet(IDB_KEY)) || {};
        const clientId = await idbGet(CLIENT_ID_KEY);
        if (saved.phase === 'running' && saved.deadline) {
          saved.remaining = Math.max(0, (saved.deadline - Date.now()) / 1000);
          saved.phase = 'paused';
        } else if (saved.phase === 'prompting' && saved.promptDeadline) {
          saved.promptRemaining = Math.max(0, (saved.promptDeadline - Date.now()) / 1000);
          saved.phase = 'paused_prompt';
        }
        saved.updatedAt = Date.now();
        await idbSet(IDB_KEY, saved);

        if (clientId) {
          fetch('/api/push/cancel', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ clientId }),
          }).catch(() => {});
        }

        if (clientList.length > 0) {
          for (const client of clientList) {
            client.postMessage({ type: 'DOUBLE_TIMER_ACTION', action: 'pause' });
          }
          await clientList[0].focus();
        }
        return;
      }

      if (clientList.length > 0) {
        await clientList[0].focus();
      } else {
        await self.clients.openWindow(data.url || '/');
      }
    })()
  );
});

self.addEventListener('message', (event) => {
  const msg = event.data;
  if (!msg || typeof msg !== 'object') return;

  if (msg.type === 'SHOW_NOTIFICATION') {
    const { title, options } = msg;
    event.waitUntil(
      self.registration.showNotification(title || 'Double Timer', {
        icon: '/pwa-192x192.png',
        badge: '/pwa-192x192.png',
        tag: 'double-timer-alert',
        renotify: true,
        ...options,
      })
    );
  }

  if (msg.type === 'CLOSE_ALERT_NOTIFICATIONS') {
    event.waitUntil(
      self.registration.getNotifications({ tag: 'double-timer-alert' }).then((list) => {
        list.forEach((n) => n.close());
      })
    );
  }
});
