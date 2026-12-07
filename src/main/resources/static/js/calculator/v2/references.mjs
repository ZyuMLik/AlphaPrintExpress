export function createReference(read, classify, render) {
    let request;
    let data;
    let status = 'idle';

    return {
        async reload() {
            request?.abort();
            const current = new AbortController();
            request = current;
            status = data ? 'refreshing' : 'loading';
            render({status, data});
            try {
                const next = await read(current.signal);
                if (current !== request) return;
                status = classify(next);
                data = next;
            } catch {
                if (current !== request) return;
                status = 'error';
            }
            render({status, data});
        }
    };
}

export function paperStatus(data) {
    if (!Array.isArray(data?.materials) || !data.materials.every(material =>
        typeof material?.name === 'string' && Array.isArray(material.densities) && material.densities.every(group =>
            Number.isInteger(group?.densityGsm) && Array.isArray(group.positions)))) {
        throw new TypeError('Expected paper materials');
    }
    return data.materials.length ? 'ready' : 'empty';
}

export function capabilitiesStatus(data) {
    if (!Array.isArray(data?.modes) || !Array.isArray(data.priceLists) || !Array.isArray(data.chromaOptions) ||
        !Array.isArray(data.finishingOperations) || !data.defaults?.sheetMm || !data.defaults.longSheetMm ||
        !Array.isArray(data.defaults.productOrientations) || !data.longSheet ||
        !Array.isArray(data.lamination?.ordinary) || !Array.isArray(data.lamination.special)) {
        throw new TypeError('Expected calculator capabilities');
    }
    return 'ready';
}
