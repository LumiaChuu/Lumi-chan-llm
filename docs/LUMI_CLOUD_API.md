# Lumi Cloud API mode

Cloud mode is optional and disabled until the user configures it. Local GGUF inference remains available and is the default on a fresh install.

## Providers

- **OpenAI** — `https://api.openai.com/v1` (default model `gpt-4o-mini`)
- **OpenRouter** — `https://openrouter.ai/api/v1` (default model `openai/gpt-4o-mini`)
- **Google Gemini** — `https://generativelanguage.googleapis.com/v1beta/openai` (OpenAI-compatible endpoint)
- **Custom API** — any HTTPS endpoint implementing `/chat/completions` with SSE streaming

Model IDs and base URLs are editable in the **API** dialog. Defaults can change as providers retire models; enter the current model ID supplied by the provider if a default is rejected.

## Configuration and storage

- The profile (provider, base URL, model, API key) is encrypted with AES-256-GCM using an Android Keystore key and stored in app-private SharedPreferences (`lumi_cloud_api_secure`).
- API keys are never placed in UI state, logs, or diagnostics.
- `CloudApiConfig.toString()` redacts the key.
- Endpoints must use HTTPS, have a valid host, and must not contain credentials, query strings, or fragments.
- Saving a config with a blank key field reuses the stored key only when the provider is unchanged.

## Request behavior

- Each cloud request is stateless: it sends the current system prompt, a bounded recent transcript (up to 6 messages / 2,400 chars, escaped as untrusted data), up to 4 approved memories (up to 1,000 chars), and the latest user message.
- HTTP errors surface only the status code, not the response body (which may echo request metadata).
- Streaming responses are filtered through the same reasoning-marker filter as local responses.
- Switching from local to cloud keeps the visible transcript; switching back to local reloads the local model and rehydrates the recent transcript into the first prompt.
- "Hapus API" deletes the stored credentials and returns to local mode.

## Privacy

Cloud mode requires the `INTERNET` permission declared in the manifest. No request is made unless the user saves a cloud configuration and selects cloud mode. In local mode the app performs no network requests.

## Validation still required

- Real API streaming with user-supplied keys for each provider is not covered by unit tests and must be verified on device.
- Abort/stop behavior during an in-flight cloud request should be verified on device.
