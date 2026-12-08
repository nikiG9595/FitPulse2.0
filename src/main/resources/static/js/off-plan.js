// "+ Добави извън режима": search ("мусака 350 г", "2 вафли"), barcode (Open Food Facts), recent foods,
// manual entry from the label and an editable preview. Saving refreshes the "Хранене за деня" card.
(() => {
    const dialog = document.querySelector('[data-offplan-dialog]');
    if (!dialog) return;
    const $ = selector => dialog.querySelector(selector);
    const msg = dialog.dataset;
    const query = $('[data-offplan-query]');
    const status = $('[data-offplan-status]');
    const results = $('[data-offplan-results]');
    const recent = $('[data-offplan-recent]');
    const recentList = $('[data-offplan-recent-list]');
    const recentMore = $('[data-offplan-recent-more]');
    const RECENT_SHOWN = 3; // "Виж още" reveals the rest (the server sends up to 6).
    const form = $('[data-offplan-form]');
    const back = $('[data-offplan-back]');
    const portions = $('[data-offplan-portions]');
    const grams = $('[data-offplan-grams]');
    const preview = $('[data-offplan-preview]');
    const error = $('[data-offplan-error]');
    const camera = $('[data-offplan-camera]');
    const video = $('[data-offplan-video]');
    const scan = $('[data-offplan-scan]');
    const values = name => $(`[data-offplan-value="${name}"]`);
    let host = null;
    let date = '';
    let timer = 0;
    let request = 0;
    let stream = null;
    let lastQuantity = null;

    const number = value => {
        const parsed = Number.parseFloat(String(value).replace(',', '.'));
        return Number.isFinite(parsed) ? parsed : 0;
    };
    const format = value => Math.round(value).toLocaleString(document.documentElement.lang || undefined);
    const csrf = () => form.querySelector('input[name="_csrf"]')?.value;

    function step(name) {
        dialog.querySelectorAll('[data-offplan-step]').forEach(part => { part.hidden = part.dataset.offplanStep !== name; });
        back.hidden = name === 'search';
        if (name === 'search') query.focus();
    }

    function setStatus(text) {
        status.textContent = text || '';
    }

    function item(content, onClick) {
        const li = document.createElement('li');
        const button = document.createElement('button');
        button.type = 'button';
        button.append(...content);
        button.addEventListener('click', onClick);
        li.append(button);
        return li;
    }

    function text(tag, value, className) {
        const element = document.createElement(tag);
        element.textContent = value;
        if (className) element.className = className;
        return element;
    }

    function sourceLabel(food) {
        return msg.msgSource.replace('{0}', food.source);
    }

    function renderResults(data) {
        results.replaceChildren();
        lastQuantity = data.quantity;
        for (const food of data.results) {
            const per100 = `${format(food.per100g.kcal)} ${msg.msgKcal} / 100 ${msg.msgGrams}`;
            const amount = food.grams
                ? `${format(food.grams)} ${msg.msgGrams} → ${format(food.per100g.kcal * food.grams / 100)} ${msg.msgKcal}`
                : per100;
            results.append(item([
                text('strong', food.name),
                text('small', [amount, food.detail].filter(Boolean).join(' · ')),
                text('small', sourceLabel(food), 'fp-offplan-result-source')
            ], () => edit(food)));
        }
    }

    async function loadRecent() {
        recent.hidden = true;
        try {
            const response = await fetch(msg.recentUrl, { cache: 'no-store', headers: { Accept: 'application/json' } });
            if (!response.ok) return;
            const entries = await response.json();
            recentList.replaceChildren(...entries.map(entry => item([
                text('strong', entry.name),
                text('small', `${format(entry.grams)} ${msg.msgGrams} · ${format(entry.calories)} ${msg.msgKcal}`),
                text('span', '+', 'fp-offplan-plus')
            ], () => repeat(entry))));
            [...recentList.children].forEach((row, index) => { row.hidden = index >= RECENT_SHOWN; });
            recentMore.hidden = entries.length <= RECENT_SHOWN;
            recent.hidden = entries.length === 0 || query.value.trim().length > 0;
        } catch {
            // Recent foods are optional.
        }
    }

    recentMore.addEventListener('click', () => {
        [...recentList.children].forEach(row => { row.hidden = false; });
        recentMore.hidden = true;
    });

    async function repeat(entry) {
        const body = new URLSearchParams({ date, _csrf: csrf() });
        try {
            const response = await fetch(`${msg.repeatUrl}${entry.id}/repeat`, { method: 'POST', body, cache: 'no-store' });
            if (response.status !== 204) throw new Error('repeat');
            finish();
        } catch {
            setStatus(msg.msgError);
        }
    }

    async function search() {
        const value = query.value.trim();
        const id = ++request;
        lastQuantity = null;
        recent.hidden = value.length > 0 || !recentList.children.length;
        if (value.length < 2) {
            results.replaceChildren();
            setStatus('');
            return;
        }
        setStatus(msg.msgSearching);
        try {
            if (/^\d{8,14}$/.test(value)) {
                const response = await fetch(msg.barcodeUrl + value, { cache: 'no-store', headers: { Accept: 'application/json' } });
                if (id !== request) return;
                if (response.ok) {
                    setStatus('');
                    edit(await response.json());
                } else {
                    results.replaceChildren();
                    setStatus(msg.msgBarcodeNone);
                }
                return;
            }
            const url = new URL(msg.searchUrl, location.href);
            url.searchParams.set('q', value);
            const response = await fetch(url, { cache: 'no-store', headers: { Accept: 'application/json' } });
            if (!response.ok) throw new Error('search');
            const data = await response.json();
            if (id !== request) return;
            renderResults(data);
            setStatus(data.results.length ? '' : msg.msgNone);
        } catch {
            if (id === request) setStatus(msg.msgOffline);
        }
    }

    function updatePreview() {
        const amount = number(grams.value);
        const factor = amount / 100;
        const kcal = number(values('kcal').value) * factor;
        const parts = [`${format(amount)} ${msg.msgGrams}`, `${format(kcal)} ${msg.msgKcal}`,
            `${msg.msgProtein} ${format(number(values('protein').value) * factor)}`,
            `${msg.msgCarbs} ${format(number(values('carbs').value) * factor)}`,
            `${msg.msgFat} ${format(number(values('fat').value) * factor)} ${msg.msgGrams}`];
        preview.textContent = amount > 0 ? parts.join(' · ') : '';
        portions.querySelectorAll('button').forEach(button => {
            button.setAttribute('aria-pressed', String(number(button.dataset.grams) === amount));
        });
    }

    /** Opens the editable preview for a found food, or empty for manual entry from the label. */
    function edit(food) {
        error.hidden = true;
        form.reset();
        $('[data-offplan-date]').value = date;
        $('[data-offplan-ref]').value = food ? food.key : 'manual';
        $('[data-offplan-name]').value = food ? food.name : query.value.replace(/\d+([.,]\d+)?\s*(кг|kg|гр?|g|мл|ml|л|бр\.?)?/gi, '').trim();
        portions.replaceChildren(...(food?.portions || []).map(portion => {
            const button = document.createElement('button');
            button.type = 'button';
            button.dataset.grams = portion.grams;
            button.textContent = `${portion.label} · ${format(portion.grams)} ${msg.msgGrams}`;
            button.addEventListener('click', () => { grams.value = portion.grams; updatePreview(); });
            return button;
        }));
        portions.hidden = !portions.children.length;
        if (food) {
            ['kcal', 'protein', 'carbs', 'fat'].forEach(name => { values(name).value = food.per100g[name]; });
        }
        const typed = !food && lastQuantity && lastQuantity.unit !== 'PIECE' ? lastQuantity.amount : '';
        grams.value = food?.grams || typed || food?.portions?.[0]?.grams || (food ? 100 : '');
        const notes = [food ? sourceLabel(food) : msg.msgSource.replace('{0}', msg.msgManual)];
        if (lastQuantity?.unit === 'ML') notes.push(msg.msgMl);
        $('[data-offplan-source]').textContent = notes.join(' ');
        step('edit');
        updatePreview();
        (food ? grams : $('[data-offplan-name]')).focus();
    }

    function finish() {
        close();
        host?.dispatchEvent(new CustomEvent('fitpulse:intake-changed'));
    }

    function stopCamera() {
        stream?.getTracks().forEach(track => track.stop());
        stream = null;
        video.srcObject = null;
        camera.hidden = true;
    }

    function close() {
        stopCamera();
        if (dialog.open) dialog.close();
    }

    const FORMATS = ['ean_13', 'ean_8', 'upc_a', 'upc_e'];
    let scannerLoading = null;

    /** The browser's own scanner (Chrome on Android), or our copy of barcode-detector + zxing-wasm (iPhone, desktop). */
    async function barcodeDetector() {
        if (window.BarcodeDetector && !window.BarcodeDetectionAPI) {
            const supported = await window.BarcodeDetector.getSupportedFormats().catch(() => []);
            if (supported.includes('ean_13')) return new window.BarcodeDetector({ formats: FORMATS });
        }
        if (!scannerLoading) {
            scannerLoading = new Promise((resolve, reject) => {
                const script = document.createElement('script');
                script.src = msg.scannerUrl;
                script.onload = resolve;
                script.onerror = reject;
                document.head.append(script);
            }).then(() => window.BarcodeDetectionAPI.prepareZXingModule({
                // The .wasm comes from our server, not from a CDN.
                overrides: { locateFile: (path, prefix) => path.endsWith('.wasm') ? new URL(msg.scannerWasm, location.href).href : prefix + path },
                fireImmediately: true
            })).catch(error => {
                scannerLoading = null;
                throw error;
            });
        }
        await scannerLoading;
        return new window.BarcodeDetectionAPI.BarcodeDetector({ formats: FORMATS });
    }

    async function startCamera() {
        try {
            stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' }, audio: false });
            video.srcObject = stream;
            camera.hidden = false;
            await video.play();
            setStatus(msg.msgScannerLoading);
            const detector = await barcodeDetector();
            setStatus('');
            while (stream) {
                const codes = await detector.detect(video).catch(() => []);
                const code = codes.find(found => /^\d{8,14}$/.test(found.rawValue));
                if (code) {
                    stopCamera();
                    query.value = code.rawValue;
                    search();
                    return;
                }
                await new Promise(resolve => setTimeout(resolve, 250));
            }
        } catch {
            stopCamera();
            setStatus(msg.msgCamera);
        }
    }

    // iPhone: the keyboard does not shrink the layout viewport, only the visual one.
    // The sheet follows the visible area so the field never slides up out of view.
    const viewport = window.visualViewport;
    function fitViewport() {
        if (!viewport) return;
        const bottom = Math.max(0, window.innerHeight - viewport.height - viewport.offsetTop);
        dialog.style.setProperty('--fp-vv-height', `${Math.round(viewport.height)}px`);
        dialog.style.setProperty('--fp-vv-bottom', `${Math.round(bottom)}px`);
    }
    function watchViewport(on) {
        if (!viewport) return;
        const method = on ? 'addEventListener' : 'removeEventListener';
        viewport[method]('resize', fitViewport);
        viewport[method]('scroll', fitViewport);
        if (on) fitViewport();
    }
    dialog.addEventListener('close', () => watchViewport(false));

    document.addEventListener('click', event => {
        const opener = event.target.closest('[data-offplan-open]');
        if (!opener) return;
        host = opener.closest('[data-intake-url]');
        date = opener.dataset.date || '';
        query.value = '';
        results.replaceChildren();
        setStatus('');
        lastQuantity = null;
        step('search');
        if (typeof dialog.showModal === 'function') dialog.showModal();
        else dialog.setAttribute('open', '');
        watchViewport(true);
        query.focus({ preventScroll: true });
        loadRecent();
    });
    query.addEventListener('input', () => {
        clearTimeout(timer);
        timer = setTimeout(search, 300);
    });
    $('[data-offplan-search-form]').addEventListener('submit', event => {
        event.preventDefault();
        clearTimeout(timer);
        search();
    });
    $('[data-offplan-manual]').addEventListener('click', () => edit(null));
    back.addEventListener('click', () => step('search'));
    $('[data-offplan-close]').addEventListener('click', close);
    dialog.addEventListener('close', stopCamera);
    form.addEventListener('input', updatePreview);
    form.addEventListener('submit', async event => {
        event.preventDefault();
        if (!form.reportValidity()) return;
        const save = form.querySelector('button[type="submit"]');
        save.disabled = true;
        error.hidden = true;
        try {
            const response = await fetch(form.action, { method: 'POST', body: new URLSearchParams(new FormData(form)), cache: 'no-store' });
            if (response.status !== 204) throw new Error('save');
            finish();
        } catch {
            error.textContent = msg.msgError;
            error.hidden = false;
        } finally {
            save.disabled = false;
        }
    });
    if (navigator.mediaDevices?.getUserMedia && window.isSecureContext && ('BarcodeDetector' in window || typeof WebAssembly === 'object')) {
        scan.hidden = false;
        scan.addEventListener('click', () => { if (!stream) startCamera(); });
        $('[data-offplan-scan-stop]').addEventListener('click', stopCamera);
    }
})();
