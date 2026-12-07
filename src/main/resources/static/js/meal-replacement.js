(() => {
    const dialog = document.querySelector('[data-replacement-dialog]');
    if (!dialog || typeof dialog.showModal !== 'function') return;

    const content = dialog.querySelector('[data-replacement-content]');
    const feedback = dialog.querySelector('[data-replacement-feedback]');
    const closeButton = dialog.querySelector('[data-replacement-close]');
    const mobile = matchMedia('(max-width: 767px)');
    const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');
    let opener;
    let pending;
    let saving = false;
    let afterClose;

    function error() {
        feedback.textContent = dialog.dataset.error;
        feedback.hidden = false;
    }

    function close() {
        if (saving || dialog.classList.contains('is-closing')) return;
        pending?.abort();
        if (reducedMotion.matches) {
            dialog.close();
            return;
        }
        dialog.classList.add('is-closing');
        window.setTimeout(() => dialog.close(), 160);
    }

    async function load(url) {
        pending?.abort();
        const request = new AbortController();
        pending = request;
        url.searchParams.set('fragment', 'true');
        feedback.textContent = dialog.dataset.loading;
        feedback.hidden = false;
        dialog.setAttribute('aria-busy', 'true');
        try {
            const response = await fetch(url, {cache: 'no-store', signal: request.signal});
            if (!response.ok || response.redirected) throw new Error();
            const html = await response.text();
            if (request.signal.aborted) return;
            content.innerHTML = html;
            dialog.scrollTop = 0;
            feedback.hidden = true;
        } catch (event) {
            if (event.name !== 'AbortError') error();
        } finally {
            if (pending === request) {
                pending = null;
                if (!saving) dialog.removeAttribute('aria-busy');
            }
        }
    }

    document.addEventListener('click', event => {
        const link = event.target.closest('[data-replacement-link]');
        if (!mobile.matches || !link || event.defaultPrevented || event.button !== 0 ||
            event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
        event.preventDefault();
        opener = link;
        content.replaceChildren();
        dialog.showModal();
        closeButton.focus();
        load(new URL(link.href));
    });

    closeButton.addEventListener('click', close);
    dialog.addEventListener('cancel', event => {
        event.preventDefault();
        close();
    });
    dialog.addEventListener('close', () => {
        dialog.classList.remove('is-closing');
        if (afterClose) {
            const complete = afterClose;
            afterClose = null;
            complete();
        } else if (opener?.isConnected) opener.focus({preventScroll: true});
    });

    dialog.addEventListener('submit', async event => {
        const form = event.target;
        if (!form.matches('[data-replacement-search], [data-replacement-confirm]')) return;
        event.preventDefault();
        if (saving || pending) return;
        const url = new URL(form.action);
        const body = new URLSearchParams(new FormData(form));
        if (form.matches('[data-replacement-search]')) {
            url.search = body;
            await load(url);
            content.querySelector('input[type="search"]')?.focus({preventScroll: true});
            return;
        }

        saving = true;
        feedback.hidden = true;
        dialog.setAttribute('aria-busy', 'true');
        const button = form.querySelector('button[type="submit"]');
        button.disabled = true;
        try {
            body.set('fragment', 'true');
            const response = await fetch(url, {method: 'POST', body, cache: 'no-store'});
            if (response.status !== 204 || response.redirected) throw new Error();
            const intake = opener.closest('[data-intake-url]');
            afterClose = () => {
                if (intake) {
                    intake.dispatchEvent(new CustomEvent('fitpulse:meal-replaced', {detail: body.get('meal')}));
                } else {
                    const meal = opener.closest('.nutrition-meal');
                    if (meal) history.replaceState(null, '', '#' + meal.id);
                    location.reload();
                }
            };
            saving = false;
            close();
        } catch {
            error();
            feedback.scrollIntoView({block: 'nearest'});
        } finally {
            saving = false;
            dialog.removeAttribute('aria-busy');
            button.disabled = false;
        }
    });
})();

