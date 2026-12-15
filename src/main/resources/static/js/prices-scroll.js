'use strict';

document.querySelectorAll('.prices-page .prices-scroll').forEach(scroll => {
    const hint = scroll.nextElementSibling;
    const update = () => {
        const overflows = scroll.scrollWidth > scroll.clientWidth;
        hint.hidden = !overflows;

        if (overflows) {
            scroll.tabIndex = 0;
            scroll.setAttribute('role', 'region');
            scroll.setAttribute('aria-describedby', hint.id);
        } else {
            scroll.removeAttribute('tabindex');
            scroll.removeAttribute('role');
            scroll.removeAttribute('aria-describedby');
        }
    };

    const observer = new ResizeObserver(update);
    observer.observe(scroll);
    observer.observe(scroll.querySelector('table'));
    update();
});
