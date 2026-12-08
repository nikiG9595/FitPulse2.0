(() => {
    const workerUrl = document.currentScript.dataset.workerUrl;
    if (window.isSecureContext && 'serviceWorker' in navigator) {
        navigator.serviceWorker.register(workerUrl).catch(error => {
            console.warn('FitPulse service worker:', error);
        });
    }

    // Install steps on the landing page show only the current phone's system (both on a computer).
    const agent = navigator.userAgent;
    if (/iPhone|iPad|iPod/.test(agent) || (/Macintosh/.test(agent) && navigator.maxTouchPoints > 1)) {
        document.documentElement.dataset.device = 'ios';
    } else if (/Android/.test(agent)) {
        document.documentElement.dataset.device = 'android';
    }

    const mobile = matchMedia('(max-width: 767px)');
    const standalone = matchMedia('(display-mode: standalone)');
    const isStandalone = () => standalone.matches || navigator.standalone === true;
    const installButtons = [...document.querySelectorAll('[data-install-fitpulse]')];
    const installDialog = document.getElementById('fp-install-dialog');
    if (installDialog && installButtons.length) {
        const menuItem = document.querySelector('.fp-install-menu-item');
        const closeButton = installDialog.querySelector('[data-install-close]');
        let installPrompt;
        let installTrigger;
        let installed = false;

        function updateInstallButtons() {
            const visible = mobile.matches && !installed && !isStandalone();
            installButtons.forEach(button => { button.hidden = !visible; });
            if (menuItem) menuItem.hidden = !visible;
        }

        window.addEventListener('beforeinstallprompt', event => {
            if (!mobile.matches || isStandalone()) return;
            event.preventDefault();
            installPrompt = event;
        });
        window.addEventListener('appinstalled', () => {
            installed = true;
            installPrompt = null;
            updateInstallButtons();
            if (installDialog.open) closeInstructions();
        });

        function restoreFocus() {
            installDialog.hidden = true;
            const target = installTrigger?.getClientRects().length
                ? installTrigger
                : document.getElementById('fitpulse-menu-toggle');
            target?.focus();
        }

        function closeInstructions() {
            if (typeof installDialog.close === 'function') installDialog.close();
            else {
                installDialog.removeAttribute('open');
                restoreFocus();
            }
        }

        function showInstructions() {
            installDialog.hidden = false;
            const ios = /iPhone|iPad|iPod/.test(navigator.userAgent) ||
                (/Macintosh/.test(navigator.userAgent) && navigator.maxTouchPoints > 1);
            installDialog.querySelector('[data-install-ios]').hidden = !ios;
            installDialog.querySelector('[data-install-browser]').hidden = ios;
            if (typeof installDialog.showModal === 'function') installDialog.showModal();
            else installDialog.setAttribute('open', '');
            closeButton.focus();
        }

        installButtons.forEach(button => button.addEventListener('click', async () => {
            if (installed || isStandalone()) return;
            installTrigger = button;
            if (installPrompt) {
                const prompt = installPrompt;
                installPrompt = null;
                try {
                    await prompt.prompt();
                    const choice = await prompt.userChoice;
                    if (choice?.outcome === 'accepted') {
                        installed = true;
                        updateInstallButtons();
                    }
                    restoreFocus();
                    return;
                } catch {
                    // A browser can withdraw an installation prompt before it is used.
                }
            }
            showInstructions();
        }));
        closeButton.addEventListener('click', closeInstructions);
        installDialog.addEventListener('close', restoreFocus);
        mobile.addEventListener('change', () => {
            updateInstallButtons();
            if (!mobile.matches && installDialog.open) closeInstructions();
        });
        standalone.addEventListener('change', updateInstallButtons);
        updateInstallButtons();
    }

    const tabs = [...document.querySelectorAll('[data-mobile-tab]')];
    if (!tabs.length) return;
    const path = location.pathname.replace(/\/+$/, '');
    const root = new URL(tabs[0].href).pathname.replace(/\/+$/, '');
    const current = path.slice(root.length);
    const sections = {
        training: /^\/(?:programs|exercises|training-sessions)(?:\/|$)/,
        nutrition: /^\/meal-plans(?:\/|$)/,
        progress: /^\/progress(?:\/|$)/,
        profile: /^\/(?:profile|journal|calendar|dashboard)(?:\/|$)/
    };
    const active = current ? tabs.find(tab => sections[tab.dataset.mobileTab]?.test(current)) : tabs[0];
    active?.setAttribute('aria-current', 'page');

    const progress = document.querySelector('[data-progress-url]');
    if (!progress) return;
    async function loadProgress() {
        if (!mobile.matches && !progress.hasAttribute('data-progress-everywhere')) return;
        mobile.removeEventListener('change', loadProgress);
        const status = progress.querySelector('[data-progress-status]');
        try {
            const response = await fetch(progress.dataset.progressUrl, {
                cache: 'no-store',
                headers: { Accept: 'application/json' }
            });
            if (!response.ok || response.redirected) return;
            const data = await response.json();
            const locale = document.documentElement.lang;
            const formatter = new Intl.NumberFormat(locale, { maximumFractionDigits: 2 });
            const weights = progress.querySelector('[data-progress-weight]');
            const workouts = progress.querySelector('[data-progress-workouts]');
            const measurements = progress.querySelector('[data-progress-measurements]');
            const measurementCount = Object.values(data.body || {}).reduce((sum, values) => sum + values.length, 0);
            if (Number.isFinite(data.latestWeight ?? data.current)) {
                const number = new Intl.NumberFormat(locale, { style: 'unit', unit: 'kilogram', maximumFractionDigits: 2 });
                weights.querySelector('dd').textContent = number.format(data.latestWeight ?? data.current);
                weights.hidden = false;
            }
            if (data.completed > 0) {
                workouts.querySelector('dd').textContent = formatter.format(data.completed);
                workouts.hidden = false;
            }
            if (measurementCount > 0) {
                measurements.querySelector('dd').textContent = formatter.format(measurementCount);
                measurements.hidden = false;
            }
            const trend = progress.querySelector('[data-progress-trend]');
            const values = (data.weights || []).map(point => point.value);
            if (trend && values.length > 1) {
                const low = Math.min(...values), high = Math.max(...values);
                trend.querySelector('polyline').setAttribute('points', values.map((value, i) =>
                    `${2 + i / (values.length - 1) * 116},${high === low ? 17 : 32 - (value - low) / (high - low) * 30}`).join(' '));
                trend.removeAttribute('hidden');
                if (data.change != null) weights.querySelector('dd').append(` · ${data.change > 0 ? '+' : ''}${formatter.format(data.change)}`);
            }
            const hasData = [weights, workouts, measurements].some(item => !item.hidden);
            progress.querySelector('[data-progress-values]').hidden = !hasData;
            progress.querySelector('[data-progress-empty]').hidden = hasData;
            status.hidden = true;
        } catch {
            // The progress link remains available when the summary cannot be retrieved.
        }
    }
    mobile.addEventListener('change', loadProgress);
    loadProgress();
})();
