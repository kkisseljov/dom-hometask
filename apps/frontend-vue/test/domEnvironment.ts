import { builtinEnvironments, type Environment } from 'vitest/environments';

const domEnvironment: Environment = {
    ...builtinEnvironments.jsdom,

    async setup(global, options) {
        // MSW uses Node's Fetch classes, which require Node's AbortSignal.
        const { AbortController, AbortSignal } = global;
        const environment = await builtinEnvironments.jsdom.setup(global, options);
        Object.assign(global, { AbortController, AbortSignal });
        return environment;
    },
};

export default domEnvironment;
