import { isNullableInteger } from '../../core/validation/isNullableInteger';
import type { AutoplayStats, AutoplaySummary } from './autoplayTypes';

const summaryPrefix = 'SUMMARY ';
const incompleteRun = 'The run result is incomplete. Spring did not provide a readable final summary.';

export async function readAutoplayProfiles(signal: AbortSignal): Promise<string[]> {
    const url = new URL('/api/v1/autoplay/profiles', window.location.origin);
    const response = await fetch(url, { signal, cache: 'no-store' });
    if (response.status !== 200) {
        throw new Error('Spring returned HTTP ' + response.status + '.');
    }

    const profiles: unknown = await response.json();
    if (!Array.isArray(profiles) || !profiles.every((key) => typeof key === 'string' && key.length > 0)) {
        throw new Error('Spring returned invalid automated play profiles.');
    }
    return profiles;
}

export async function startAutoplay(
    profile: string,
    signal: AbortSignal,
    onMessage: (line: string) => void,
): Promise<AutoplaySummary> {
    const url = new URL('/api/v1/autoplay/runs', window.location.origin);
    const response = await fetch(url, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ profile }),
        signal,
    }).catch(() => {
        throw new Error('Could not connect to Spring to start automated play. Try again.');
    });
    if (response.status !== 200) {
        throw new Error(await launchError(response));
    }
    if (!response.body) {
        throw new Error(incompleteRun);
    }
    return readRunStream(response.body, onMessage);
}

async function launchError(response: Response): Promise<string> {
    if (response.status === 400) {
        const error = await response.json().catch(() => null);
        if (error?.code === 'UNKNOWN_PROFILE') {
            return 'Spring no longer recognizes this profile. Reopen Automated play to refresh the profiles.';
        }
        if (error?.code === 'INVALID_REQUEST') {
            return 'Spring rejected the run request. Select a profile and try again.';
        }
    }
    return 'Could not start automated play. Spring returned HTTP ' + response.status + '.';
}

async function readRunStream(
    body: ReadableStream<Uint8Array>,
    onMessage: (line: string) => void,
): Promise<AutoplaySummary> {
    const reader = body.getReader();
    const decoder = new TextDecoder('utf-8', { fatal: true });
    let pending = '';
    let summaryLine: string | undefined;

    try {
        while (true) {
            const { done, value } = await reader.read();
            if (done) {
                pending += decoder.decode();
                break;
            }

            pending += decoder.decode(value, { stream: true });
            let lineEnd = pending.indexOf('\n');
            while (lineEnd !== -1) {
                const line = pending.slice(0, lineEnd);
                pending = pending.slice(lineEnd + 1);
                if (summaryLine !== undefined) {
                    throw new Error(incompleteRun);
                }
                if (line.startsWith(summaryPrefix)) {
                    summaryLine = line.slice(summaryPrefix.length);
                } else {
                    onMessage(line);
                }
                lineEnd = pending.indexOf('\n');
            }
        }

        // The summary is terminal only when EOF follows its line feed.
        if (pending.length !== 0 || summaryLine === undefined) {
            throw new Error(incompleteRun);
        }
        const summary: unknown = JSON.parse(summaryLine);
        if (!isAutoplaySummary(summary)) {
            throw new Error(incompleteRun);
        }
        return summary;
    } catch {
        void reader.cancel().catch(() => {});
        throw new Error(incompleteRun);
    } finally {
        reader.releaseLock();
    }
}

function isAutoplayStats(value: unknown): value is AutoplayStats {
    if (typeof value !== 'object' || value === null) {
        return false;
    }
    const stats = value as Record<string, unknown>;
    const fields = [
        stats.lives,
        stats.gold,
        stats.level,
        stats.score,
        stats.highScore,
        stats.turn,
    ];
    return fields.every(isNullableInteger);
}

function isAutoplaySummary(value: unknown): value is AutoplaySummary {
    if (typeof value !== 'object' || value === null) {
        return false;
    }
    const summary = value as Record<string, unknown>;
    const hasSessionId = summary.sessionId === null || typeof summary.sessionId === 'string';
    const hasProfile = typeof summary.profile === 'string' && summary.profile.length > 0;
    const hasStopReason = typeof summary.stopReason === 'string' && summary.stopReason.length > 0;
    const hasStats = summary.stats === null || isAutoplayStats(summary.stats);
    return hasSessionId && hasProfile && hasStopReason && hasStats && isNullableInteger(summary.firstTargetTurn);
}
