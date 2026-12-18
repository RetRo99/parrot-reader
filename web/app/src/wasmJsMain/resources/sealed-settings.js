// SecureSettings is synchronous. Decrypt before Koin starts; keep clear values only in memory.
(() => {
    const prefix = 'parrot.sealed.v1:';
    const clearedKey = 'parrot.sealed.clear.v1';
    const markerAge = 30 * 24 * 60 * 60 * 1000;
    // Server definitions carry secret custom headers, so seal the whole record.
    const names = ['RegisteredServers', 'CatalogueSources', 'ServerCredentials', 'OpdsCredentials', 'ReadwiseToken', 'HardcoverToken', 'AskService', 'SpeechEndpoint'];
    const starts = ['cloud_session_', 'cloud_reauthentication_account_', 'pending_cloud_authentication_', 'pending_cloud_terms_acceptance_', 'sync_cursor_'];
    const secret = (key) => names.some((name) => key === name || key.startsWith('user_') && key.endsWith('_' + name)) || starts.some((start) => key.startsWith(start));
    const keys = (storage) => Array.from({ length: storage.length }, (_, i) => storage.key(i));
    const warn = (event, key) => console.warn('PARROTWEB sealed settings: ' + event, key ?? '');

    async function indexedKeyStore() {
        const db = await new Promise((resolve, reject) => {
            const request = indexedDB.open('parrot-secrets', 1);
            request.onupgradeneeded = () => request.result.createObjectStore('keys');
            request.onsuccess = () => resolve(request.result);
            request.onerror = () => reject(request.error);
            request.onblocked = () => reject(new Error('Secret key database blocked'));
        });
        db.onversionchange = () => db.close();
        const transaction = (write, value) => new Promise((resolve, reject) => {
            const tx = db.transaction('keys', write ? 'readwrite' : 'readonly');
            const store = tx.objectStore('keys');
            const request = write ? store.add(value, 'aes-gcm') : store.get('aes-gcm');
            tx.oncomplete = () => resolve(write ? value : request.result);
            tx.onabort = () => reject(tx.error);
            tx.onerror = () => {}; // onabort reports the transaction failure, never an uncommitted key.
        });
        return {
            get: () => transaction(false),
            create: async () => {
                const key = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
                try { return await transaction(true, key); }
                catch (error) {
                    // Another tab may have created it first; never overwrite its key.
                    const existing = await transaction(false);
                    if (existing) return existing;
                    throw error;
                }
            },
        };
    }

    async function open(disk = localStorage, suppliedKeyStore) {
        const clear = new Map(), revisions = new Map(), orders = new Map();
        // Every write carries (time, tab id); the newest one wins across tabs, whatever order seals finish in.
        const tab = Math.random().toString(36).slice(2) + Date.now().toString(36);
        let lastTime = 0;
        const nextOrder = () => ({ t: lastTime = Math.max(Date.now(), lastTime + 1), tab });
        const newer = (a, b) => a.t > b.t || a.t === b.t && a.tab > b.tab;
        const orderOf = (stored) => { try { const v = JSON.parse(stored); return { t: Number(v.t) || 0, tab: String(v.tab ?? '') }; } catch (_) { return { t: 0, tab: '' }; } };
        // A removal leaves a marker with its order, so another tab's older pending seal cannot bring the value back.
        const removed = (raw) => { try { return JSON.parse(raw).gone === true; } catch (_) { return false; } };
        // Markers contain no secret; expire them even when IndexedDB cannot be read.
        // shortcut: pruned only at open, so a tab left open over 30 days with a still-unsealed older write could revive a removed value; reload clears it (QA-BUG-0740).
        for (const stored of keys(disk).filter(k => k === clearedKey || k.startsWith(prefix))) {
            const raw = disk.getItem(stored);
            if (removed(raw) && orderOf(raw).t < Date.now() - markerAge) disk.removeItem(stored);
        }
        const clearedAfter = (order) => {
            const raw = disk.getItem(clearedKey);
            return raw !== null && !newer(order, orderOf(raw));
        };
        const inflight = new Set();
        let key;
        try {
            const keyStore = suppliedKeyStore ?? await indexedKeyStore();
            key = await keyStore.get();
            // create() may return another tab's key; only failed decryption proves a value is lost.
            if (!key) key = await keyStore.create();
        } catch (_) { warn('key unavailable; legacy values retained'); }

        const seal = async (name, value, order) => {
            if (!key) throw new Error('Secret key unavailable');
            const iv = crypto.getRandomValues(new Uint8Array(12));
            const data = await crypto.subtle.encrypt({ name: 'AES-GCM', iv, additionalData: new TextEncoder().encode(name) }, key, new TextEncoder().encode(value));
            return JSON.stringify({ t: order.t, tab: order.tab, iv: btoa(String.fromCharCode(...iv)), data: btoa(Array.from(new Uint8Array(data), (b) => String.fromCharCode(b)).join('')) });
        };
        const unseal = async (name, stored) => {
            const bytes = (value) => Uint8Array.from(atob(value), (c) => c.charCodeAt(0));
            const value = JSON.parse(stored);
            const data = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: bytes(value.iv), additionalData: new TextEncoder().encode(name) }, key, bytes(value.data));
            return new TextDecoder().decode(data);
        };
        for (const stored of keys(disk).filter((k) => k.startsWith(prefix))) {
            const name = stored.slice(prefix.length);
            if (!key) continue; // An unavailable database is not evidence that its key is gone.
            if (clearedAfter(orderOf(disk.getItem(stored)))) { disk.removeItem(stored); continue; }
            if (removed(disk.getItem(stored))) { orders.set(name, orderOf(disk.getItem(stored))); continue; }
            try { const raw = disk.getItem(stored); clear.set(name, await unseal(name, raw)); orders.set(name, orderOf(raw)); }
            catch (_) {
                disk.removeItem(stored);
                warn('unreadable sealed value removed', name);
            }
        }
        // Write ciphertext successfully before deleting any legacy value, including on retries.
        for (const name of keys(disk).filter(secret)) {
            const value = disk.getItem(name);
            try {
                const order = nextOrder(), sealed = await seal(name, value, order);
                const current = disk.getItem(prefix + name);
                // Another tab wrote or removed it later: its value (already loaded above, or none) wins over this legacy one.
                if (clearedAfter(order) || current !== null && newer(orderOf(current), order)) { disk.removeItem(name); continue; }
                clear.set(name, value);
                orders.set(name, order);
                disk.setItem(prefix + name, sealed);
                disk.removeItem(name);
            } catch (_) { clear.set(name, value); warn('migration failed; plain value retained', name); }
        }
        const notifyFailed = (name) => {
            handle.onSaveFailed?.(name);
            try { globalThis.dispatchEvent(new Event('parrot-sealed-save-failed')); } catch (_) {}
        };
        const logicalKeys = () => [...new Set([...keys(disk).filter((k) => k !== clearedKey && !(k.startsWith(prefix) && removed(disk.getItem(k)))).map((k) => k.startsWith(prefix) ? k.slice(prefix.length) : k), ...clear.keys()])];
        const storage = {
            get length() { return logicalKeys().length; },
            key: (i) => logicalKeys()[i] ?? null,
            getItem: (name) => secret(name) ? clear.get(name) ?? null : disk.getItem(name),
            setItem(name, value) {
                value = String(value);
                if (!secret(name)) return disk.setItem(name, value);
                if (!key) { notifyFailed(name); throw new Error('Secure storage is unavailable; cannot save credentials'); }
                clear.set(name, value);
                const revision = (revisions.get(name) ?? 0) + 1;
                revisions.set(name, revision);
                // shortcut: WebCrypto is async, so a tab closed within the few milliseconds of one seal can still lose that write
                // (the previous sealed value then stays); it cannot be closed without storing plain text. Seals run unchained so
                // each write waits only for its own encryption; the revision keeps an older, later-finishing seal from winning.
                const order = nextOrder();
                orders.set(name, order);
                const persist = async () => {
                    const sealed = await seal(name, value, order);
                    if (revisions.get(name) !== revision) return;
                    const current = disk.getItem(prefix + name);
                    if (clearedAfter(order) || current !== null && newer(orderOf(current), order)) return; // another tab wrote later
                    disk.setItem(prefix + name, sealed);
                    disk.removeItem(name);
                };
                // A failure after setItem returned is retried once, then the app is told; never stored plain.
                const write = (async () => {
                    try { await persist(); }
                    catch (_) {
                        try { await persist(); }
                        catch (_) {
                            // Roll back only this failed write; disk or local memory may change during decryption.
                            while (revisions.get(name) === revision) {
                                const raw = disk.getItem(prefix + name);
                                let saved = disk.getItem(name);
                                if (raw !== null && !removed(raw)) {
                                    try { saved = await unseal(name, raw); }
                                    catch (_) { saved = null; }
                                }
                                if (revisions.get(name) !== revision) break;
                                if (disk.getItem(prefix + name) !== raw) continue;
                                if (saved === null) clear.delete(name); else clear.set(name, saved);
                                if (raw === null) orders.delete(name); else orders.set(name, orderOf(raw));
                                break;
                            }
                            warn('write failed; previous stored value retained', name);
                            notifyFailed(name);
                        }
                    }
                })().finally(() => inflight.delete(write));
                inflight.add(write);
            },
            removeItem(name) {
                revisions.set(name, (revisions.get(name) ?? 0) + 1);
                clear.delete(name);
                disk.removeItem(name);
                if (secret(name)) {
                    const order = nextOrder();
                    orders.set(name, order);
                    disk.setItem(prefix + name, JSON.stringify({ t: order.t, tab, gone: true }));
                } else disk.removeItem(prefix + name);
            },
            clear() {
                const order = nextOrder();
                disk.setItem(clearedKey, JSON.stringify({ ...order, gone: true }));
                logicalKeys().forEach((name) => storage.removeItem(name));
            },
        };
        // A `storage` event from another tab: decrypt that key again unless this tab holds a newer write.
        const reload = async (name) => {
            const raw = disk.getItem(prefix + name);
            if (raw === null || clearedAfter(orderOf(raw))) { clear.delete(name); orders.delete(name); revisions.set(name, (revisions.get(name) ?? 0) + 1); return; }
            const order = orderOf(raw), mine = orders.get(name);
            if (mine && !newer(order, mine)) return;
            if (removed(raw)) { clear.delete(name); orders.set(name, order); return; }
            try {
                const value = await unseal(name, raw);
                if (disk.getItem(prefix + name) !== raw) return; // changed while decrypting; that change brings its own reload
                clear.set(name, value); orders.set(name, order);
            }
            catch (_) { warn('unreadable sealed value from another tab', name); }
        };
        const refresh = async (stored) => {
            if (!key) return;
            if (stored === null || stored === clearedKey) {
                const names = new Set([...clear.keys(), ...keys(disk).filter((k) => k.startsWith(prefix)).map((k) => k.slice(prefix.length))]);
                for (const name of names) await reload(name);
            } else if (stored.startsWith(prefix)) await reload(stored.slice(prefix.length));
        };
        const handle = { storage, refresh, onSaveFailed: null, flush: async () => { while (inflight.size) await Promise.all([...inflight]); } };
        if (typeof globalThis.addEventListener === 'function') globalThis.addEventListener('storage', (event) => { if (event.storageArea === disk) refresh(event.key).catch(() => {}); });
        return handle;
    }
    globalThis.parrotSealedSettings = { open };
})();
