const {readFileSync} = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const script = readFileSync(path.join(__dirname, '../../main/resources/static/js/request-feedback.js'), 'utf8');

module.exports = function loadRequestFeedback(context) {
    context.window ??= {};
    context.document.baseURI ??= 'http://localhost/ape/page';
    context.document.currentScript ??= {dataset: {loginUrl: '/ape/login'}};
    Object.assign(context, {URL, AbortSignal, AbortController, DOMException});
    if (!context.sessionStorage) {
        const drafts = new Map();
        context.sessionStorage = {
            getItem: key => drafts.get(key) ?? null,
            setItem: (key, value) => drafts.set(key, value),
            removeItem: key => drafts.delete(key)
        };
    }
    vm.createContext(context);
    vm.runInContext(script, context);
    return context;
};
