(() => {
    const host = document.querySelector('[data-intake-url]');
    if (!host) return;
    const media = matchMedia('(max-width: 767px)');
    // The "Днес" dashboard shows the card on every screen size; "Моят режим" only on phones.
    const everywhere = host.hasAttribute('data-intake-everywhere');
    const mobile = { get matches() { return everywhere || media.matches; }, addEventListener: (type, listener) => media.addEventListener(type, listener) };
    const content = host.querySelector('[data-intake-content]');
    const status = host.querySelector('[data-intake-status]');
    const retry = host.querySelector('[data-intake-retry]');
    let busy = false;
    let date = '';
    let historyPlan = '';
    let mealToReopen = null;

    function showError(visible) {
        status.hidden = !visible;
        retry.hidden = !visible;
    }

    async function loadCard(openPortions = []) {
        const url = new URL(host.dataset.intakeUrl, location.href);
        if (date) url.searchParams.set('date', date);
        if (historyPlan) url.searchParams.set('historyPlan', historyPlan);
        const response = await fetch(url, { cache: 'no-store' });
        if (!response.ok || response.redirected) throw new Error('Cannot load daily intake');
        content.innerHTML = await response.text();
        openPortions.forEach(id => {
            const details = document.getElementById(id);
            if (details) details.open = true;
        });
    }

    async function refresh(form, control) {
        if (!mobile.matches || busy) return;
        busy = true;
        showError(false);
        const openPortions = [...content.querySelectorAll('details[open]')].map(details => details.id);
        const originalControls = [...content.querySelectorAll('input, select, button:not(:disabled)')].filter(item => !item.disabled);
        const data = form ? new URLSearchParams(new FormData(form)) : null;
        const oldPlan = control?.selectedOptions
            ? [...control.options].find(option => option.defaultSelected)?.value
            : null;
        originalControls.forEach(item => { item.disabled = true; });
        host.setAttribute('aria-busy', 'true');
        try {
            let failed = false;
            if (form) {
                try {
                    const response = await fetch(form.action, { method: 'POST', body: data, cache: 'no-store' });
                    failed = response.status !== 204 || response.redirected;
                } catch {
                    failed = true;
                }
            }
            await loadCard(control?.tagName === 'SELECT' ? [] : openPortions);
            showError(failed);
        } catch {
            if (control?.type === 'checkbox') control.checked = control.defaultChecked;
            if (oldPlan) control.value = oldPlan;
            showError(true);
        } finally {
            originalControls.forEach(item => { item.disabled = false; });
            busy = false;
            host.removeAttribute('aria-busy');
            if (control) document.getElementById(control.id)?.focus({ preventScroll: true });
            if (mealToReopen !== null) void refreshReplacedMeal();
        }
    }

    content.addEventListener('change', event => {
        const control = event.target;
        if (control.matches('[data-intake-date]')) {
            if (!control.value || !control.validity.valid) return;
            date = control.value;
            historyPlan = '';
            refresh();
            return;
        }
        if (control.matches('[data-intake-history]')) {
            date = content.querySelector('[data-intake-date]').value;
            historyPlan = control.value;
            refresh();
            return;
        }
        if (control.form && control.matches('input[type="checkbox"]')) refresh(control.form, control);
    });
    content.addEventListener('submit', event => {
        const form = event.target;
        if (busy || (form.dataset.confirm && !window.confirm(form.dataset.confirm))) {
            event.preventDefault();
            return;
        }
        if (form.matches('[data-intake-post]')) {
            event.preventDefault();
            refresh(form);
            return;
        }
        if (!form.matches('[data-intake-select]')) return;
        event.preventDefault();
        historyPlan = '';
        refresh(form);
    });
    content.addEventListener('click', event => {
        const button = event.target.closest('[data-intake-day]');
        if (!button || button.disabled || busy) return;
        date = button.dataset.intakeDay;
        historyPlan = '';
        refresh();
    });
    retry.addEventListener('click', () => refresh());
    async function refreshReplacedMeal() {
        if (busy || !mobile.matches) return;
        const index = mealToReopen;
        mealToReopen = null;
        await refresh();
        const portion = content.querySelector(`[data-intake-meal="${index}"]`);
        if (portion) {
            portion.open = true;
            portion.querySelector('summary')?.focus({preventScroll: true});
        }
    }
    // Saved from the "+ Добави извън режима" dialog.
    host.addEventListener('fitpulse:intake-changed', () => refresh());
    host.addEventListener('fitpulse:meal-replaced', event => {
        mealToReopen = event.detail;
        void refreshReplacedMeal();
    });
    mobile.addEventListener('change', () => refresh());
    document.addEventListener('visibilitychange', () => {
        if (!document.hidden) refresh();
    });
    refresh();
})();
