# Lumi Cloud API mode

Cloud mode is optional and disabled until the user configures it. Local GGUF inference remains available and is the default on a fresh install.

## Providers

- **OpenAI** — `https://api.openai.com/v1` (default model `gpt-4o-mini`)
- **OpenRouter** — `https://openrouter.ai/api/v1` (default model `openai/gpt-4o-mini`)
- **Google Gemini** — `https://generativelanguage.googleapis.com/v1beta/openai` (OpenAI-compatible endpoint)
- **Custom API** — any HTTPS endpoint implementing `/chat/completions` with SSE streaming
- **Server pribadi (PC)** — your own OpenAI-compatible server on the home network (for example `llama-server`). It is the only provider that may use plain `http://`, and only toward private IP literals (`10.x`, `172.16–31.x`, `192.168.x`, `100.64–127.x` such as Tailscale, `127.x`, `localhost`, IPv6 `::1`/`fc00::/7`). DNS names are rejected for http on purpose; `https://` works with any host. The API key is optional.

Model IDs and base URLs are editable in the **API** dialog. Defaults can change as providers retire models; enter the current model ID supplied by the provider if a default is rejected.

OpenRouter model IDs use the `publisher/model` form. For example, NVIDIA Nemotron 3 Ultra (free) uses `nvidia/nemotron-3-ultra-550b-a55b:free`. When loading an existing OpenRouter profile, Lumi migrates the known legacy typo `nvidia_nemotron-3-ultra-550b-a55b:free` to that canonical ID. Other model IDs and providers are left unchanged.

## Configuration and storage

- The profile (provider, base URL, model, API key) is encrypted with AES-256-GCM using an Android Keystore key and stored in app-private SharedPreferences (`lumi_cloud_api_secure`).
- If stored encrypted values exist but neither copy can be decrypted/parsed, loading fails closed: startup reports the unreadable saved profile and preserves the stored bytes rather than treating the app as unconfigured and overwriting them later. Explicitly deleting the profile is also verified with a synchronous `commit()` and surfaces a failure.
- A second recovery copy encrypted with a random app-private AES-256-GCM key is stored alongside the Keystore copy. It is used only if the Keystore copy cannot be decrypted (for example after key invalidation across updates/backups). The recovery key lives in the same app-private preferences; this keeps API access working while remaining protected by Android app sandboxing, but it is weaker than Keystore-only protection against a compromised/rooted device.
- Saves use synchronous `commit()`, then read back and compare the stored profile before success is reported. Any storage/Keystore failure is displayed inside the **API** dialog and in the status bar instead of failing silently.
- The **API** dialog keeps open while saving, disables controls during verification, shows the real error if saving fails, and displays "API key tersimpan & terenkripsi" when a key is loaded after relaunch.
- API keys are never placed in UI state, logs, or diagnostics.
- `CloudApiConfig.toString()` redacts the key.
- The key is never displayed again after saving; leave the field blank to reuse the stored key when the provider is unchanged.
- Endpoints must use HTTPS (except the private-server provider, see above), have a valid host, and must not contain credentials, query strings, or fragments. The app allows cleartext traffic at the platform level so that the private-server provider can work; `CloudApiConfig.validate()` is the gate that keeps every other provider on HTTPS, and redirects are disabled for http requests.
- Saving a config with a blank key field reuses the stored key only when the provider is unchanged.

## Request behavior

- Each cloud request is stateless: it sends the current system prompt, a bounded recent transcript (up to 6 messages / 2,400 chars, escaped as untrusted data), up to 4 approved memories (up to 1,000 chars), and the latest user message.
- HTTP errors surface the status code and a fixed explanation. For request errors only (400, 404, 422) the provider's own short JSON `error.message` is appended as `Pesan provider: …`, so a 404 says why (for example "No endpoints found matching your data policy"). It is capped at 200 characters, whitespace-collapsed, and the configured API key and any long opaque token are redacted. Bodies of other statuses (401, 403, 5xx) and non-JSON bodies are never shown, because they may echo key fragments or request content.
- A 404 for an OpenRouter model ending in `:free` adds a hint: free models can be removed, or blocked when the account's privacy settings reject free endpoints (openrouter.ai/settings/privacy).
- Diagnostic `perf_cloud` log lines print the model ID exactly as sent (including `/`); only commas and line breaks are replaced.
- Streaming responses are filtered through the same reasoning-marker filter as local responses.
- If a provider or proxy answers HTTP 200 with a plain single-line JSON body instead of an event stream, an `error` object is reported as a failure and a complete non-streamed `choices[0].message.content` is shown as the reply, rather than producing a silent empty reply. Multi-line (pretty-printed) JSON bodies are not parsed and still end as an empty reply.
- A malformed endpoint (for example one containing spaces) is rejected as an invalid profile in the **API** dialog instead of raising an unhandled exception.
- Switching from local to cloud keeps the visible transcript; switching back to local reloads the local model and rehydrates the recent transcript into the first prompt.
- "Hapus API" deletes the stored credentials and returns to local mode.

## Privacy

Cloud mode requires the `INTERNET` permission declared in the manifest. No request is made unless the user saves a cloud configuration and selects cloud mode. In local mode the app performs no network requests.

## Validation still required

- Real API streaming with user-supplied keys for each provider is not covered by unit tests and must be verified on device.
- Abort/stop behavior during an in-flight cloud request should be verified on device.

## Running Qwen2.5-VL abliterated on your PC (Server pribadi)

The model `mradermacher/Qwen2.5-VL-7B-Instruct-abliterated-GGUF` is too large for on-phone inference, so run it on a PC and let Lumi talk to it over Wi-Fi:

1. Install [llama.cpp](https://github.com/ggml-org/llama.cpp) on the PC and start the server (a Q4_K_M quantisation needs about 6 GB of RAM/VRAM; pick the quantisation you can afford). For vision input, also load the matching `mmproj` file that comes with the model repository:

   ```
   llama-server -hf mradermacher/Qwen2.5-VL-7B-Instruct-abliterated-GGUF --host 0.0.0.0 --port 8080
   ```

   Add `--api-key YOUR_SECRET` if you want a key. Only expose the port to your home network, never to the internet.
2. In Lumi open **API**, choose **Server pribadi (PC)**, set the base URL to `http://<PC-IP>:8080/v1` (find the IP with `ipconfig`/`ip addr`), keep the model ID (llama-server ignores it) and enter the key only if you set one. The phone must be on the same Wi-Fi (or the same Tailscale network).
3. Press **Simpan & gunakan**.

Notes: the Python `transformers.AutoModel.from_pretrained(...)` snippet from the model card is for PC/server Python and is not used by the app. Lumi currently sends text only, so image input is not yet used (planned with the photo feature).
