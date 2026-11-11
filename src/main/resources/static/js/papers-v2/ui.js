(() => {
    const page = document.querySelector('body.papers-v2');
    const menuToggle = page.querySelector('#menuToggle');
    const sections = page.querySelector('#sectionLinks');
    const dropdowns = page.querySelectorAll('.pv2-nav-dropdown');
    const dialog = page.querySelector('#dialog');
    const about = page.querySelector('#about');

    menuToggle.hidden = false;
    menuToggle.addEventListener('click', () => {
        const expanded = menuToggle.getAttribute('aria-expanded') === 'true';
        menuToggle.setAttribute('aria-expanded', String(!expanded));
        if (expanded) {
            sections.querySelector('details[open]')?.removeAttribute('open');
        }
    });

    document.addEventListener('click', event => {
        for (const dropdown of dropdowns) {
            if (!dropdown.contains(event.target)) {
                dropdown.open = false;
            }
        }
    });

    page.addEventListener('keydown', event => {
        if (event.key !== 'Escape' || dialog.open) {
            return;
        }

        const dropdown = event.target.closest('.pv2-nav-dropdown[open]');
        if (dropdown) {
            dropdown.open = false;
            dropdown.querySelector('summary').focus();
        } else if (menuToggle.getClientRects().length &&
                   menuToggle.getAttribute('aria-expanded') === 'true') {
            menuToggle.click();
            menuToggle.focus();
        }
    });

    about.addEventListener('click', () => {
        about.focus({preventScroll: true});
        dialog.showModal();
        dialog.querySelector('#aboutContent').scrollTop = 0;
    });

    dialog.querySelector('#close').addEventListener('click', () => dialog.close());
    dialog.addEventListener('click', event => {
        if (event.target === dialog) {
            dialog.close();
        }
    });

    const tableScroll = page.querySelector('#stockScroll');
    const scrollHint = page.querySelector('#scrollHint');
    const observer = new ResizeObserver(() => {
        const overflows = tableScroll.scrollWidth > tableScroll.clientWidth;
        scrollHint.hidden = !overflows;
        if (overflows) {
            tableScroll.setAttribute('tabindex', '0');
            tableScroll.setAttribute('aria-describedby', scrollHint.id);
        } else {
            tableScroll.removeAttribute('tabindex');
            tableScroll.removeAttribute('aria-describedby');
        }
    });
    observer.observe(tableScroll);
    observer.observe(tableScroll.querySelector('table'));
})();
