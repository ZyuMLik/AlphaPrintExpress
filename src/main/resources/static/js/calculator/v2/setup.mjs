import {createReference, paperStatus, capabilitiesStatus} from './references.mjs';
import {attachPaperPicker} from './paper-picker.mjs';
import {attachCapabilities} from './capabilities.mjs';
import {attachStandardForm} from './standard-form.mjs';
import {createCalculation} from './calculation.mjs';
import {createCalculationClient} from './calculation-client.mjs';
import {attachCalculationResult} from './calculation-result.mjs';
import {attachOrderCopy} from './order-copy.mjs';

const root = document.querySelector('.ape-calculator-v2');
const changed = () => form.refresh();
const paper = attachPaperPicker(root, changed);
const capabilities = attachCapabilities(root, changed);
const client = createCalculationClient({
    url: root.dataset.calculateUrl, sessionUrl: root.dataset.sessionUrl,
    csrfHeader: document.querySelector('meta[name="_csrf_header"]')?.content,
    csrfToken: document.querySelector('meta[name="_csrf"]')?.content
});
const renderResult = attachCalculationResult(root, basis => calculation.selectBasis(basis));
const renderCopy = attachOrderCopy(root);
const calculateButton = root.querySelector('.cv2-calculate');
const calculation = createCalculation(client, (state, basis, command) => {
    renderResult(state, basis);
    renderCopy(state.response, basis, command);
}, () => reloadCapabilities(), ready => calculateButton.toggleAttribute('data-ready-cue', ready));
const form = attachStandardForm(root, paper, capabilities, calculation);

function connect(name, url, classify, view) {
    const reload = root.querySelector('#cv2-' + name + '-reload');
    const reloadLabel = reload.getAttribute('aria-label');
    const resource = createReference(async signal => {
        const {data} = await window.apeRequest.request(url, {
            mode: 'same-origin', cache: 'no-store', headers: {Accept: 'application/json'}, signal
        });
        return data;
    }, classify, state => {
        reload.disabled = ['loading', 'refreshing'].includes(state.status);
        reload.textContent = state.status === 'error' ? 'Повторить загрузку' : 'Обновить';
        reload.setAttribute('aria-label', reloadLabel.replace('Обновить', reload.textContent));
        view.render(state);
        form.referenceChanged(name, state);
    });
    reload.addEventListener('click', () => resource.reload());
    resource.reload();
    return resource.reload;
}

connect('paper', root.dataset.paperUrl, paperStatus, paper);
const reloadCapabilities = connect('capabilities', root.dataset.capabilitiesUrl, capabilitiesStatus, capabilities);
