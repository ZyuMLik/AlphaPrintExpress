const paper=[
['A-01','Мелованная глянцевая',115,'660 × 960','250 л.','Крылова'],['A-02','Мелованная матовая',150,'660 × 960','420 л.','Крылова'],['B-03','Офсетная',80,'660 × 960','1 200 л.','Крылова'],['С-01','Дизайнерская Ivory с тиснением, текстурная',250,'700 × 1000','160 л.','Крылова'],['С-02','Картон хром-эрзац',280,'720 × 1020','300 л.','Крылова'],['D-01','Самоклеящаяся глянцевая',135,'660 × 960','180 л.','Крылова'],['D-02','Крафт-бумага',90,'840 × 1190','500 л.','Крылова'],
['E-10','Маджестик настоящее серебро',300,'323 × 488','1 л.','Маркса'],['E-11','Мелованная глянцевая',300,'323 × 488','120 л.','Маркса'],['E-13','Бумага дизайнерская лён, белая',240,'700 × 1000','210 л.','Маркса']];

const paperSearch = document.getElementById('paperSearch');
const cellSearch = document.getElementById('cellSearch');
const tabs = document.querySelectorAll('.tab');
const stock = document.getElementById('stock');
const empty = document.getElementById('empty');
let branch = 'Крылова';

function normalize(value) {
    return String(value).toLowerCase().replaceAll('ё', 'е').trim();
}

function render() {
    const terms = normalize(paperSearch.value).split(/\s+/).filter(Boolean);
    const cell = normalize(cellSearch.value);
    const matching = paper.filter(row =>
        (branch === 'Все' || row[5] === branch) &&
        normalize(row[0]).includes(cell) &&
        terms.every(term => /^\d+$/.test(term)
            ? String(row[2]) === term
            : normalize(row[1]).includes(term))
    );

    stock.replaceChildren();
    for (const row of matching) {
        const tr = document.createElement('tr');
        for (let index = 0; index < row.length; index++) {
            const td = document.createElement('td');
            if (index === 0 || index === 4) {
                const pill = document.createElement('span');
                pill.className = index === 0 ? 'pill' : 'remaining';
                pill.textContent = row[index];
                td.append(pill);
            } else {
                td.textContent = index === 2 ? row[index] + ' г/м²' : row[index];
            }
            tr.append(td);
        }
        stock.append(tr);
    }
    empty.hidden = matching.length > 0;
}

for (const tab of tabs) {
    tab.setAttribute('aria-pressed', tab.classList.contains('active'));
    tab.addEventListener('click', () => {
        branch = tab.dataset.branch;
        for (const item of tabs) {
            item.classList.toggle('active', item === tab);
            item.setAttribute('aria-pressed', item === tab);
        }
        render();
    });
}
paperSearch.addEventListener('input', render);
cellSearch.addEventListener('input', render);
render();

const tableScroll = document.getElementById('stockScroll');
const scrollHint = document.getElementById('scrollHint');
const resizeObserver = new ResizeObserver(() => {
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
resizeObserver.observe(tableScroll);
resizeObserver.observe(tableScroll.querySelector('table'));

const menuToggle = document.getElementById('menuToggle');
menuToggle.addEventListener('click', () => {
    const isOpen = menuToggle.getAttribute('aria-expanded') === 'true';
    menuToggle.setAttribute('aria-expanded', String(!isOpen));
});

const dialog = document.getElementById('dialog');
const aboutContent = document.getElementById('aboutContent');
const loginContent = document.getElementById('loginContent');

function openDialog(event) {
    const opener = event.currentTarget;
    const isLogin = opener.id === 'login';
    dialog.setAttribute('aria-labelledby', isLogin ? 'loginTitle' : 'shaktiTitle');
    dialog.classList.toggle('login', isLogin);
    aboutContent.hidden = isLogin;
    loginContent.hidden = !isLogin;
    opener.focus({preventScroll: true});
    dialog.showModal();
    if (!isLogin) aboutContent.scrollTop = 0;
}

document.getElementById('about').addEventListener('click', openDialog);
document.getElementById('login').addEventListener('click', openDialog);
document.getElementById('close').addEventListener('click', () => dialog.close());
dialog.addEventListener('click', event => {
    if (event.target === dialog) dialog.close();
});
document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && !dialog.open && menuToggle.getClientRects().length &&
            menuToggle.getAttribute('aria-expanded') === 'true') {
        menuToggle.setAttribute('aria-expanded', 'false');
        menuToggle.focus();
    }
});
