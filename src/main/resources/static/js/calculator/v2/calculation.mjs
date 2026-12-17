export function selectedFullYield(response, basis) {
    const full = response?.production.fullYield;
    return basis === 'FULL_YIELD' && response?.production.status === 'PLANNED' && full?.status === 'CALCULATED'
        ? full : undefined;
}

export function canViewBasis(response, basis) {
    return Boolean(response && (basis === 'PRODUCTION'
        || (basis === 'COMMERCIAL' && response.commercial.status !== 'NOT_APPLICABLE')
        || selectedFullYield(response, basis)));
}

/** A request may publish only while it owns both the active slot and the current order revision. */
export function createCalculation(client, render, reloadCapabilities, renderReadyCue) {
    let submission;
    let active;
    let phase = 'idle';
    let lastResponse;
    let lastCommand;
    let basis = 'PRODUCTION';
    let cueOffered = false;

    function show(state, command, reset = false) {
        phase = state.phase;
        lastResponse = state.response;
        lastCommand = command;
        basis = 'PRODUCTION';
        render(state, basis, lastCommand);
        if (reset || phase === 'result') cueOffered = false;
        if (!submission || (phase !== 'idle' && phase !== 'stale')) renderReadyCue?.(false);
        else if (!cueOffered) {
            cueOffered = true;
            renderReadyCue?.(true);
        }
    }

    function update(next, reset = false) {
        const changed = submission?.revision !== next?.revision;
        submission = next;
        if (!changed && !reset) return;
        active?.controller.abort();
        active = undefined;
        if (reset) show({phase: 'idle'}, undefined, true);
        else if (['pending', 'result', 'stale'].includes(phase)) show({phase: 'stale'});
        else if (phase !== 'session') show({phase: 'idle'});
    }

    async function submit() {
        if (!submission || active) return;
        const {command, revision} = submission;
        const request = {controller: new AbortController()};
        const {signal} = request.controller;
        const current = () => active === request && submission?.revision === revision;
        active = request;
        show({phase: 'pending'});
        try {
            const sent = structuredClone(command);
            const response = await client.calculate(sent, signal);
            if (current()) show({phase: 'result', response}, sent);
        } catch (error) {
            if (!current()) return;
            if (error.kind !== 'csrf') {
                show({phase: 'error', error});
                return;
            }
            try {
                await client.refreshSession(signal);
                if (!current()) return;
                // Reload invalidates readiness until the new session's capabilities have been checked.
                active = undefined;
                show({phase: 'session'});
                reloadCapabilities();
            } catch {
                if (current()) show({phase: 'error', error: {kind: 'session'}});
            }
        } finally {
            if (active === request) active = undefined;
        }
    }

    function selectBasis(next) {
        if (next === basis || !canViewBasis(lastResponse, next)) return;
        basis = next;
        render({phase, response: lastResponse}, basis, lastCommand);
    }

    return {update, submit, selectBasis, currentResponse: () => lastResponse};
}
