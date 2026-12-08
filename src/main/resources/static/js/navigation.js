(() => {
    // Carry the complete current internal location, including an anchor, from every visible auth link.
    const here=window.location.pathname;
    if(!/\/(login|register)\/?$/.test(here))document.querySelectorAll('a[href]').forEach(link=>{
        const url=new URL(link.href,window.location.href);
        if(!link.hasAttribute('data-fixed-return')&&url.origin===window.location.origin&&/\/(login|register)\/?$/.test(url.pathname)){
            url.searchParams.set('returnTo',here+window.location.search+window.location.hash);link.href=url.toString();
        }
    });
    const toggle = document.getElementById('fitpulse-menu-toggle'), menu = document.getElementById('fitpulse-menu');
    if (!toggle || !menu) return;
    const nav = menu.closest('.fit-nav');
    const member = nav.classList.contains('nav-member');
    if (nav.classList.contains('nav-with-banner')) {
        const updateNavBackground = () => nav.classList.toggle('is-scrolled', window.scrollY > 0);
        window.addEventListener('scroll', updateNavBackground, {passive: true});
        updateNavBackground();
    }
    const wide = window.matchMedia('(min-width: 768px)');
    const expanded = () => !member;
    const actions = toggle.closest('.nav-actions') || toggle;
    const layout = menu.closest('.nav-layout'), slogan = layout.querySelector('.nav-slogan'), identity = layout.querySelector('.nav-identity');
    function align() {
        const width = (expanded() ? menu : actions).getBoundingClientRect().width;
        layout.classList.toggle('slogan-inline', 2 * Math.max(identity.getBoundingClientRect().width, width) + slogan.getBoundingClientRect().width + 32 <= layout.clientWidth);
        document.documentElement.style.setProperty('--fitpulse-header-height',Math.ceil(nav.getBoundingClientRect().height)+'px');
    }
    const observer = new ResizeObserver(align); [nav,layout,identity,menu,actions,slogan].forEach(e => observer.observe(e));
    document.fonts.ready.then(align); align();
    const items = () => [...menu.querySelectorAll('a,button')].filter(e => e.getClientRects().length && !e.disabled);
    function open(value, focus) {
        menu.classList.toggle('show', value); toggle.setAttribute('aria-expanded', String(value));
        toggle.setAttribute('aria-label', value ? toggle.dataset.closeLabel : toggle.dataset.openLabel);
        if (value && focus) {const list=items(); (focus==='last'?list.at(-1):list[0])?.focus();}
    }
    if (member) {toggle.setAttribute('aria-haspopup','menu');menu.querySelector('ul').setAttribute('role','menu');menu.querySelectorAll('li').forEach(e=>e.setAttribute('role','none'));menu.querySelectorAll('a,button').forEach(e=>e.setAttribute('role','menuitem'));}
    toggle.addEventListener('click',()=>open(!menu.classList.contains('show')));
    toggle.addEventListener('keydown',event=>{if(['ArrowDown','ArrowUp'].includes(event.key)){event.preventDefault();open(true,event.key==='ArrowUp'?'last':'first');}});
    menu.addEventListener('keydown',event=>{
        const list=items(), index=list.indexOf(document.activeElement);
        if(['ArrowDown','ArrowUp','Home','End'].includes(event.key)){
            event.preventDefault();const next=event.key==='Home'?0:event.key==='End'?list.length-1:(index+(event.key==='ArrowDown'?1:-1)+list.length)%list.length;list[next]?.focus();
        }
    });
    document.addEventListener('keydown',event=>{if(event.key==='Escape'&&menu.classList.contains('show')){event.preventDefault();open(false);toggle.focus();}});
    document.addEventListener('click',event=>{if(!menu.contains(event.target)&&!toggle.contains(event.target))open(false);});
    layout.addEventListener('focusout',()=>setTimeout(()=>{if(!layout.contains(document.activeElement))open(false);},0));
    menu.addEventListener('click',event=>{
        const item = event.target.closest('a,button');
        if (item && !item.closest('.fp-installed-preferences') && !expanded()) open(false);
    });
    wide.addEventListener('change',()=>{open(false);align();});
    const path=window.location.pathname.replace(/\/$/,''), profile=menu.querySelector('[data-profile-link]');
    const root=profile?new URL(profile.href).pathname.replace(/\/profile\/?$/,''):'';
    const personal=profile&&['/profile','/dashboard','/journal','/calendar','/progress','/training-sessions'].some(part=>path===root+part||path.startsWith(root+part+'/'));
    // Mark only the closest item: the longest matching path. Exercises fall back to "programs" only without their own item.
    const links=[...menu.querySelectorAll('a.nav-link')];
    let best=null, bestLength=-1;
    if(personal)best=profile;
    else links.forEach(link=>{const target=new URL(link.href).pathname.replace(/\/$/,'');if((path===target||path.startsWith(target+'/'))&&target.length>bestLength){best=link;bestLength=target.length;}});
    if(!best&&path.startsWith(root+'/exercises'))best=links.find(link=>new URL(link.href).pathname.replace(/\/$/,'')===root+'/programs')||null;
    if(best)best.setAttribute('aria-current','page');
})();

(() => {
    const toast=document.getElementById('login-toast');
    if(!toast)return;
    document.body.append(toast);
    setTimeout(()=>toast.classList.add('is-leaving'),3600);
    setTimeout(()=>toast.remove(),4000);
})();

// Shared pager: choosing a page in "Страница [N ▾] от M" opens it straight away.
document.addEventListener('change', event => {
    const select = event.target.closest && event.target.closest('[data-pager-select]');
    if (select && select.form) select.form.submit();
});
