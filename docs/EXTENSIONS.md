# Luric community extensions

Add a community `registry.json` from **Settings → Extensions**. The catalog accepts the SpotiFLAC `.sflx` and legacy `.spotiflac-ext` ZIP packages, as well as Luric's declarative JSON manifests. Enabled providers run in the order shown on that screen.

SpotiFLAC packages contain `manifest.json` and `index.js` at the archive root. Their JavaScript runs in an embedded QuickJS sandbox. The app connects extension search hooks to search, the provider's stream/download hook to playback and downloads, and `fetchLyrics` to lyrics lookup. Script search can return tracks, videos, albums, artists, and playlists; albums, artists, and playlists can open through `getAlbum`, `getArtist`, and `getPlaylist`. A manifest's `qualityOptions` are offered when choosing a playback or download quality. The extension's network calls and returned media URLs are limited to HTTPS hosts declared in `permissions.network`; redirects are checked too. Extension storage and files are isolated per extension and require their matching manifest permission.

## Registry

Publish a `registry.json` at the root of the repository:

```json
{
  "version": 1,
  "name": "Community sources",
  "extensions": [
    {
      "id": "example-source",
      "name": "Example Source",
      "version": "1.0.0",
      "description": "Search, stream and lyrics from Example",
      "manifest_url": "https://example.org/luric/example-source.json",
      "sha256": "64 lowercase hexadecimal characters"
    }
  ]
}
```

`manifest_url` may also be named `manifestUrl`. `sha256` is the SHA-256 digest of the exact manifest response body. A registry row may include its manifest inline under `manifest`.

For a SpotiFLAC package, use `download_url` or `downloadUrl` and set `sha256` to the package archive's SHA-256. The app checks the archive checksum before installing it. The package must include root `manifest.json` and `index.js` files.

## SpotiFLAC package

The manifest follows the SpotiFLAC shape. The `name` value must match the registry row's `id`.

```json
{
  "name": "example-source",
  "displayName": "Example Source",
  "version": "1.0.0",
  "description": "Search, downloads and lyrics from Example",
  "type": ["metadata_provider", "download_provider", "lyrics_provider"],
  "permissions": {
    "network": ["api.example.org", "cdn.example.org"],
    "storage": true,
    "file": false
  }
}
```

`index.js` calls `registerExtension({...})`. Search hooks include `customSearch(query, {limit, filter})`, `searchTracks(query, limit)`, and optional `searchArtists`, `searchAlbums`, `searchPlaylists`, or `searchVideos` hooks. The `customSearch` filter values are `all`, `track`, `video`, `album`, `artist`, and `playlist`. Search rows may use `item_type` (or `type`) with `track`, `video`, `album`, `artist`, or `playlist`; common fields include `id`, `name`, `artists`, `album_name`, `duration_ms`, and `images`. For entity results, the app calls `getAlbum(id)`, `getArtist(id)`, or `getPlaylist(id)` when the row is opened. Playback calls `getDownloadUrl(trackId, quality)` or, when absent, `download(trackId, quality, path, null, options)` and uses its returned stream/file URL. `qualityOptions` in the manifest supplies the quality choices shown in the app. Lyrics use `fetchLyrics(title, artist, album, durationSeconds)` and may return synced `lines` or `plainLyrics`.

The sandbox exposes `http.get/post/put/patch/delete/request`, synchronous `fetch`, `log`, `storage`, `utils`, and an extension-private `file` directory. `initialize` receives an empty configuration object because per-extension settings are not exposed in this app yet. Providers that require user-entered credentials or a custom `download()` file-writing pipeline need a package variant with the supported hooks above.

## Manifest

Each endpoint is optional. Network hosts must be listed under `permissions.network`; all endpoint and returned stream URLs must use HTTPS.

```json
{
  "id": "example-source",
  "name": "Example Source",
  "version": "1.0.0",
  "description": "Example provider",
  "permissions": {
    "network": ["api.example.org", "cdn.example.org"]
  },
  "search": {
    "url": "https://api.example.org/search?q={query}",
    "resultsPath": "data.tracks",
    "fields": {
      "id": "id",
      "videoId": "built_in_video_id",
      "title": "title",
      "artist": "artist",
      "album": "album",
      "durationMs": "duration_ms",
      "thumbnail": "cover_url"
    }
  },
  "stream": {
    "url": "https://api.example.org/stream?id={id}&quality={qualityKbps}",
    "resultPath": "data",
    "fields": {
      "url": "url",
      "mimeType": "mime_type",
      "bitrateKbps": "bitrate_kbps",
      "headers": "headers"
    }
  },
  "lyrics": {
    "url": "https://api.example.org/lyrics?title={title}&artist={artist}",
    "resultPath": "data",
    "fields": {
      "synced": "syncedLyrics",
      "plain": "plainLyrics"
    }
  }
}
```

Field paths are dot-separated JSON object keys; numeric path parts select array entries. Search results must be an array. `stream.fields.url` must resolve to a direct audio URL. Lyrics may provide synced LRC text, plain text, or both.

Endpoints use GET by default. Set `method` to `POST` and provide a JSON object in `body` for POST APIs, for example `"body": {"query": "{query}"}`. URL placeholders are URL-encoded; body placeholders are inserted as JSON string values. Available placeholders are `{query}`, `{id}`, `{videoId}`, `{title}`, `{artist}`, `{durationMs}`, and `{qualityKbps}`. For a track returned by this extension, `{id}` is its source track ID. For another track, `{id}` and `{videoId}` are the original provider ID; the title, artist, and duration are supplied when known.

Search `fields.videoId` is optional. Set it when the result should be played through Luric's built-in stream resolver. Otherwise the result uses this extension's stream resolver (or another installed download provider).

Use only endpoints you control or are authorized to access. Registry entries can be removed from the app without uninstalling their extensions; installed manifests can be disabled or removed independently.
