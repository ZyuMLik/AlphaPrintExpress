const form = document.querySelector('form[action*="calculator"]');
const input = name => form.elements.namedItem(name);
function assert(condition, message) {
    if (!condition) throw new Error(message);
}

function same(actual, expected, label) {
    assert(JSON.stringify(actual) === JSON.stringify(expected),
        label + ': ' + JSON.stringify({actual, expected}));
}

const change = (id, value) => {
    const field = document.getElementById(id);
    field.value = value;
    assert(field.value === value, id + ' fixture option ' + value);
    field.dispatchEvent(new Event('change', {bubbles: true}));
};
const set = (name, value) => {
    input(name).value = String(value);
    input(name).dispatchEvent(new Event('input', {bubbles: true}));
};
function checkSize(fields, width, height) {
    same(fields.map(name => input(name).value), [String(width), String(height)], fields.join('/'));
}

function selectSize(id, selection, fields, width, height) {
    change(id, selection);
    checkSize(fields, width, height);
}

const product = ['widthProduct', 'heightProduct'];
const paper = ['widthPaper', 'heightPaper'];
const cover = ['widthPaperCover', 'heightPaperCover'];
const block = ['widthPaperBlock', 'heightPaperBlock'];
const ordinary = 'Titan, мел. TITAN';
const special = 'Color Copy/Colotech';

function exercise(kind) {
    same(window.calcErrors, [], 'initial JavaScript errors');
    assert(!window.jQuery && !Array.from(document.scripts).some(script => script.src.includes('cdnjs')), 'CDN dependency');
    selectSize('dimensionsProduct', '74x105', product, 74, 105);
    selectSize('dimensionsProduct', '210x297', product, 210, 297);
    selectSize('dimensionsProduct', '0x0', product, 0, 0);
    if (kind === 'brochures') {
        selectSize('dimensionsProduct', '148x210', product, 148, 210);
        for (const [id, dimensions] of [['paperCover', cover], ['paperBlock', block]]) {
            selectSize(id, special, dimensions, 320, 450);
            selectSize(id, ordinary, dimensions, 324, 487);
            selectSize(id, special, dimensions, 320, 450);
            selectSize(id, 'Пластик белый Синк', dimensions, 320, 450);
            selectSize(id, ordinary, dimensions, 324, 487);
        }
        selectSize('paperCover', special, cover, 320, 450);
        checkSize(block, 324, 487);
    } else {
        selectSize('dimensionsProduct', '90x50', product, 90, 50);
        same(input('cutMarksDistance').value, '2.5', 'business card marks');
        const formats = [
            ['324x470', 324, 470, '2.5'],
            ['320x450', 320, 450, '3'],
            ['324x487', 324, 487, '2.5'],
            ['0x0', 0, 0, '3'],
        ];
        for (const [format, w, h, marks] of formats) {
            selectSize('dimensionsPaper', format, paper, w, h);
            same(input('cutMarksDistance').value, marks,'marks after ' + format);
        }
        selectSize('dimensionsProduct', '105x148', product, 105, 148);
        selectSize('dimensionsPaper', '324x487', paper, 324, 487);
        same(input('cutMarksDistance').value, '3', 'non-card marks');
        if (kind === 'prices') {
            const materials = [
                [special, 320, 450],
                [ordinary, 324, 487],
                ['С/к плёнка белая и прозрачная', 320, 450],
                [ordinary, 324, 487],
                ['Пластик прозрачный Кернау', 320, 450],
                [ordinary, 324, 487],
                [special, 320, 450],
            ];
            for (const [name, w, h] of materials) {
                selectSize('namePaper', name, paper, w, h);
            }
        } else {
            selectSize('dimensionsPaper', '324x470', paper, 324, 470);
        }
    }
    same(window.calcErrors, [], 'handler JavaScript errors');
    set('widthProduct', 110);
    set('heightProduct', 145);
    set('quantityOfProduct', kind === 'brochures' ? 8 : 100);
    assert(form.checkValidity(), 'manual control form validity');
    const data = new FormData(form);
    data.delete('_csrf');
    const expected = Object.fromEntries(data);
    if (kind === 'prices') {
        expected.postPrintingProcessing = data.getAll('postPrintingProcessing').filter(value => value !== 'endList');
    }
    return expected;
}
