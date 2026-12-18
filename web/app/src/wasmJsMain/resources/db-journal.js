// How each database is kept in the browser without writing the whole of it after every change.
// BrowserSqlDriver.kt holds the database in memory (sql.js); IndexedDB (database "parrot", object
// store "databases") holds, per database name:
// - "<name>": a snapshot, the whole database (sql.js export), with "<name>#journal-seq", the
//   number of the last write it contains, put in the same IndexedDB transaction;
// - "<name>#log-<13 digits>": the log, the writes made since: each entry a list of records
//   { seq, sql, params } in the order they ran, keyed by its first number.
//
// - The driver records every write statement with its values, in the order they ran (a
//   transaction's statements when it commits). Each record gets the next number of its database.
// - On the next turn of the event loop, the records not yet confirmed go into the log in one
//   small IndexedDB transaction; when it completes they are confirmed.
// - When the log is long (snapshotDue), and when a database closes, the driver writes a new
//   snapshot; the same IndexedDB transaction deletes the log entries it contains. A transaction
//   happens whole or not at all, so a page closed in the middle leaves the old snapshot and log.
// - When the page is hidden or closed, the records not yet confirmed are also written to
//   localStorage at once (synchronously, so a closing page finishes it).
// - At the next open, the records numbered after the snapshot (log and localStorage) are run
//   again, in order, before anything reads the database. Statements, not values, and only those
//   after the snapshot: nothing older can be applied over something newer.
// - A snapshot counts once IndexedDB confirms it; one that fails is due again at once.
// - A log that cannot be run, and a database moved aside, are kept under other names, not deleted.
// One tab at a time holds the app (Main.kt), so no two pages number writes of the same database.
// Numbers of a name only grow, also across a database moved aside or deleted.
// Self-check: node web/tools/db-journal-check.mjs
(() => {
    const journal = globalThis.parrotJournal = {};
    // A snapshot is due after this many writes or bytes in the log; replaying them at the next
    // open takes milliseconds.
    journal.SNAPSHOT_AFTER_WRITES = 1000;
    journal.SNAPSHOT_AFTER_BYTES = 1024 * 1024;
    const log = {};       // database name -> [{ seq, sql, params }] not yet in a confirmed snapshot, in order
    const confirmed = {}; // database name -> every record up to this number is in IndexedDB
    const last = {};      // database name -> the last number given out
    const logBytes = {};  // database name -> about how many bytes the log holds since the snapshot
    const logKeys = {};   // database name -> Set of its log entries' keys in IndexedDB
    const due = {};       // database name -> a log write waits for the next turn
    const unsaved = {};   // database name -> its last snapshot failed
    const gen = {};       // database name -> bumped when it is moved aside or deleted: a write
                          // that began before must not touch the database made after
    const key = (name) => "parrot-journal:" + name;
    const logPrefix = (name) => name + "#log-";
    const store = () => globalThis.parrotDb; // { idb, saved } (BrowserSqlDriver.kt)
    const savedSeq = (name) => store().saved[name + "#journal-seq"] || 0;
    const unconfirmed = (name) => (log[name] || []).filter((r) => r.seq > (confirmed[name] || 0));
    const sizeOf = (sql, params) => sql.length + (params || []).reduce((n, p) => n + (p instanceof Uint8Array ? p.length : String(p).length), 0);
    const stamp = () => String(Date.now()).padStart(13, "0");
    // The copies `prefix` + stamp beyond the newest `keep`, with their own records ("<copy>#...").
    const beyond = (prefix, keep) => {
        const saved = store().saved;
        return Object.keys(saved).filter((k) => k.startsWith(prefix) && !k.includes("#")).sort().reverse().slice(keep)
            .flatMap((copy) => Object.keys(saved).filter((k) => k === copy || k.startsWith(copy + "#")));
    };
    const toText = (list) => JSON.stringify(list, (_, v) => v instanceof Uint8Array ? { $bytes: Array.from(v) } : v);
    const fromText = (text) => JSON.parse(text, (_, v) => v && typeof v === "object" && Array.isArray(v.$bytes) ? new Uint8Array(v.$bytes) : v);
    // One IndexedDB transaction; `failed` runs when it aborts or cannot begin. Never throws: a
    // hidden page must still reach localStorage.
    const write = (name, put, deleted = [], done = () => {}, failed = () => {}) => {
        const fail = (error) => { console.error("Parrot database write failed (" + name + "): " + error); failed(); };
        let tx;
        try {
            tx = store().idb.transaction("databases", "readwrite");
        } catch (error) {
            // The connection was closed under the page (Safari for a background page, clearing
            // site data): this write is tried again later, on a new connection.
            store().reconnect?.();
            return fail(error);
        }
        const records = tx.objectStore("databases");
        for (const [k, v] of put) records.put(v, k);
        for (const k of deleted) records.delete(k);
        tx.oncomplete = done;
        tx.onabort = () => fail(tx.error);
        tx.commit?.(); // at once, not after the next turn of the event loop: a closing page has none
    };
    // Every log key of `name`: those read at start and those written since.
    const keysOf = (name) => [...new Set([
        ...Object.keys(store().saved).filter((k) => k.startsWith(logPrefix(name))),
        ...(logKeys[name] || []),
    ])];

    journal.record = (name, sql, params) => {
        last[name] = (last[name] || 0) + 1;
        (log[name] ||= []).push({ seq: last[name], sql, params: params ?? null });
        logBytes[name] = (logBytes[name] || 0) + sizeOf(sql, params);
        if (due[name]) return;
        due[name] = true;
        setTimeout(() => { due[name] = false; journal.writeLog(name); }, 0);
    };
    // The number a snapshot made now contains.
    journal.lastSeq = (name) => last[name] || 0;
    journal.writtenSinceSnapshot = (name) => journal.lastSeq(name) > savedSeq(name) || !!unsaved[name];
    // shortcut: a failed snapshot is tried again only after the next write (or at close); a
    // create or migration whose snapshot keeps failing (quota) leaves the log that follows it
    // unable to run at the next start (kept aside, see replay). Retry on a timer if that is seen.
    journal.snapshotDue = (name) => !!unsaved[name] ||
        journal.lastSeq(name) - savedSeq(name) >= journal.SNAPSHOT_AFTER_WRITES || (logBytes[name] || 0) >= journal.SNAPSHOT_AFTER_BYTES;

    // The records not yet confirmed go into the log as one entry. An entry that failed is written
    // again with the next, under the same key, so the log never has a gap.
    journal.writeLog = (name) => {
        const list = unconfirmed(name);
        if (!list.length) return;
        const at = logPrefix(name) + String(list[0].seq).padStart(13, "0"), upTo = list[list.length - 1].seq, g = gen[name];
        (logKeys[name] ||= new Set()).add(at);
        write(name, [[at, list]], [], () => {
            if (gen[name] !== g) return;
            confirmed[name] = Math.max(confirmed[name] || 0, upTo);
            store().logWrites = (store().logWrites || 0) + 1;
        });
    };

    // The whole database as the new snapshot; the log entries it contains are deleted with it.
    // It counts (saved, the log trimmed) only once IndexedDB confirms it.
    // export() closes and reopens the database: it must not run inside a transaction.
    journal.snapshot = (db, name) => {
        const started = performance.now();
        const bytes = db.export();
        const exported = performance.now();
        const seq = journal.lastSeq(name), keys = keysOf(name), g = gen[name];
        logKeys[name] = new Set(); // a failed log entry written again from now on is not one of these
        write(name, [[name, bytes], [name + "#journal-seq", seq]], keys, () => {
            if (gen[name] !== g) return;
            const saved = store().saved;
            saved[name] = bytes;
            saved[name + "#journal-seq"] = seq;
            for (const k of keys) delete saved[k];
            log[name] = (log[name] || []).filter((r) => r.seq > seq);
            logBytes[name] = log[name].reduce((n, r) => n + sizeOf(r.sql, r.params), 0);
            confirmed[name] = Math.max(confirmed[name] || 0, seq);
            unsaved[name] = false;
            store().saves = (store().saves || 0) + 1;
            store().lastSave = { name, bytes: bytes.length, exportMs: exported - started, ms: performance.now() - started };
        }, () => {
            if (gen[name] !== g) return;
            unsaved[name] = true;
            for (const k of keys) logKeys[name].add(k); // still there
        });
    };

    // The page is being hidden or closed: what is not confirmed goes to IndexedDB (it may not
    // finish) and to localStorage (it does).
    journal.hidden = () => {
        for (const name of Object.keys(log)) {
            journal.writeLog(name);
            try {
                const list = unconfirmed(name);
                if (list.length) localStorage.setItem(key(name), toText(list));
                else localStorage.removeItem(key(name));
            } catch (error) {
                // Too large for localStorage: an older, shorter journal may stay; it is still
                // newer than the snapshot (see replay).
                console.warn("PARROTWEB journal not kept for " + name + ": " + error);
            }
        }
    };

    // One IndexedDB transaction puts `put` and deletes `gone` plus every log entry of `name`; then
    // the page forgets the log. Its number is kept: the next database of the name follows on.
    const replace = (name, put, gone) => {
        gone = [...new Set([...gone, ...keysOf(name)])];
        write(name, put, gone);
        const saved = store().saved;
        for (const k of gone) delete saved[k];
        for (const [k, v] of put) saved[k] = v;
        for (const map of [log, confirmed, logBytes, logKeys, unsaved]) delete map[name];
        gen[name] = (gen[name] || 0) + 1;
        try { localStorage.removeItem(key(name)); } catch (_) {}
    };

    // The database moved aside under a new name, with every write the page has of it (where iPhone
    // moves the file aside); the newest three copies kept. Answers the new name, null if none.
    journal.setAside = (name) => {
        const saved = store().saved;
        if (!saved[name]) return null;
        const aside = name + ".recovery-" + stamp();
        const put = [[aside, saved[name]], [aside + "#journal-seq", savedSeq(name)]];
        const after = (log[name] || []).filter((r) => r.seq > savedSeq(name));
        if (after.length) put.push([aside + "#log", after]);
        replace(name, put, [name, name + "#journal-seq", ...beyond(name + ".recovery-", 2)]);
        return aside;
    };

    // The database deleted, snapshot and log.
    journal.remove = (name) => replace(name, [], [name, name + "#journal-seq"]);

    // Runs on `db` (sql.js, opened from the snapshot) the records the snapshot is missing, from the
    // log and localStorage, in one transaction. Answers how many ran; -1 when they could not (the
    // database stays as the snapshot and the log is dropped). Records that do not follow on from
    // the snapshot (it was lost, or is from elsewhere) are not run.
    journal.replay = (db, name) => {
        const after = savedSeq(name);
        const found = new Map(); // seq -> record
        for (const k of keysOf(name)) {
            (logKeys[name] ||= new Set()).add(k);
            for (const r of store().saved[k]) found.set(r.seq, { ...r, logged: true });
        }
        let kept = [];
        try { kept = fromText(localStorage.getItem(key(name)) || "[]"); } catch (_) {}
        // A database opened again in the same page also gets the writes still on their way.
        for (const r of kept.concat(log[name] || [])) if (!found.has(r.seq)) found.set(r.seq, { ...r, logged: r.seq <= (confirmed[name] || 0) });
        const all = [...found.values()].sort((a, b) => a.seq - b.seq);
        const missing = all.filter((r) => r.seq > after);
        // Numbers only grow, also past a dropped log: a later write must not reuse one. The
        // snapshot then stands for them, so the next writes follow on from it. The dropped writes
        // are kept under "<name>.dropped-<time>" (the newest three), not run and not deleted.
        const top = all.reduce((max, r) => Math.max(max, r.seq), Math.max(last[name] || 0, after));
        const drop = () => {
            const records = all.map(({ seq, sql, params }) => ({ seq, sql, params }));
            replace(name, [[name + ".dropped-" + stamp(), records], [name + "#journal-seq", top]], beyond(name + ".dropped-", 2));
            last[name] = top;
            return -1;
        };
        last[name] = top;
        if (!missing.length) return 0;
        if (missing[0].seq !== after + 1 || missing.some((r, i) => r.seq !== missing[0].seq + i)) {
            console.warn("PARROTWEB journal of " + name + " does not follow its saved database; dropped");
            return drop();
        }
        try {
            db.run("BEGIN TRANSACTION");
            for (const r of missing) db.run(r.sql, r.params ?? undefined);
            db.run("COMMIT");
        } catch (error) {
            try { db.run("ROLLBACK"); } catch (_) {}
            console.warn("PARROTWEB journal of " + name + " could not be applied (" + error + "); dropped");
            return drop();
        }
        log[name] = missing.map(({ seq, sql, params }) => ({ seq, sql, params }));
        logBytes[name] = missing.reduce((n, r) => n + sizeOf(r.sql, r.params), 0);
        const firstUnlogged = missing.find((r) => !r.logged);
        confirmed[name] = firstUnlogged ? firstUnlogged.seq - 1 : top;
        if (firstUnlogged) journal.writeLog(name); // only in localStorage until now
        return missing.length;
    };

    // For checks (drive.mjs "place"): the databases this page holds (not those moved aside), and a
    // copy of one as the page holds it, the snapshot with the log run on it. Close it after use.
    journal.names = () => [...new Set([
        ...Object.keys(store().saved).filter((k) => store().saved[k] instanceof Uint8Array && !k.includes(".recovery-")),
        ...Object.keys(log),
    ])];
    journal.open = (SQL, name) => {
        const db = new SQL.Database(store().saved[name]);
        for (const r of log[name] || []) if (r.seq > savedSeq(name)) db.run(r.sql, r.params ?? undefined);
        return db;
    };
})();
