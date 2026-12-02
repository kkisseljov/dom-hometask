export function isNullableInteger(value: unknown): boolean {
    return value === null || (typeof value === 'number' && Number.isInteger(value));
}
