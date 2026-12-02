const wholePercent = new Intl.NumberFormat('en', {
    style: 'percent',
    maximumFractionDigits: 0,
    signDisplay: 'never',
});

export function formatWholePercent(value: number | null): string {
    return value === null ? '—' : wholePercent.format(value);
}
