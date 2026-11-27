export function createGameApi(record) {
  async function request(method, path) {
    const url = '/api/v2' + path
    const entry = { method, url, status: null, body: '', error: '' }

    try {
      const response = await fetch(url, {
        method,
        cache: 'no-store',
        signal: AbortSignal.timeout(16000),
      })
      entry.status = response.status
      entry.body = await response.text()

      if (!response.ok) {
        throw new Error(method + ' ' + url + ' returned HTTP ' + response.status)
      }
      try {
        return JSON.parse(entry.body)
      } catch {
        throw new Error(method + ' ' + url + ' returned invalid JSON')
      }
    } catch (error) {
      entry.error = error.message
      throw error
    } finally {
      record(entry)
    }
  }

  const gamePath = (gameId) => '/' + encodeURIComponent(gameId)

  return {
    start: () => request('POST', '/game/start'),
    messages: (gameId) => request('GET', gamePath(gameId) + '/messages'),
    solve: (gameId, adId) =>
      request('POST', gamePath(gameId) + '/solve/' + encodeURIComponent(adId)),
    shop: (gameId) => request('GET', gamePath(gameId) + '/shop'),
    buy: (gameId, itemId) =>
      request('POST', gamePath(gameId) + '/shop/buy/' + encodeURIComponent(itemId)),
    investigate: (gameId) => request('POST', gamePath(gameId) + '/investigate/reputation'),
  }
}
