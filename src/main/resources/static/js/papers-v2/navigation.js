(() => {
    const nav = document.querySelector('.pv2-nav');
    if (!nav) return;

    const menuToggle = nav.querySelector('#menuToggle');
    const sections = nav.querySelector('#sectionLinks');
    const dropdowns = nav.querySelectorAll('.pv2-nav-dropdown');
    const dialog = document.querySelector('body.papers-v2')?.querySelector('#dialog');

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

    document.addEventListener('keydown', event => {
        if (event.key !== 'Escape' || dialog?.open) {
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
})();
