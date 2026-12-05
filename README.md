# independent-intelij-ai-plugin

![Build](https://github.com/piotr-szybicki/independent-intelij-ai-plugin/workflows/Build/badge.svg)
[![Version](https://img.shields.io/jetbrains/plugin/v/MARKETPLACE_ID.svg)](https://plugins.jetbrains.com/plugin/MARKETPLACE_ID)
[![Downloads](https://img.shields.io/jetbrains/plugin/d/MARKETPLACE_ID.svg)](https://plugins.jetbrains.com/plugin/MARKETPLACE_ID)

## Checking and repairing edited files

Enable `analyse_and_fix` in the chat's tools to let the assistant check a file after editing.
It runs fresh IDE analysis for errors and warnings. If there are problems, a separate repair chat
uses the calling chat's model and configuration, receives the entire file and diagnostics, and
returns a complete replacement. Analysis and repair repeat until the file is clean. The repair
chat is saved under its original chat in history, and edits use the normal change review flow.

The original assistant receives only `No problems Found` or `Problems were detected and fixed`.
Cancellation, failed analysis, incomplete model output, concurrent edits, or repairs that make no
progress return an error instead of claiming success. Files are never clipped to fit the model's
context window. Use `get_file_problems` for read-only diagnostics; `apply_quick_fix` is no longer available.

## Packaging it and installation

`buildPlugin` produces the installable distribution ZIP:

```bash
./gradlew buildPlugin
```

The archive lands in `build/distributions/`, named from `rootProject.name` in
[settings.gradle.kts](./settings.gradle.kts) and `version` in [gradle.properties](./gradle.properties)
— currently:

```
build/distributions/IntelliJ Platform Plugin Template-0.0.1.zip
```

Install that file into a real IDE with <kbd>Settings</kbd> > <kbd>Plugins</kbd> > <kbd>⚙️</kbd> >
<kbd>Install Plugin from Disk…</kbd>, then restart. Remember the IDE only picks up
`INTELIJ_AI_SETTINGS`, so set them as user environment
variables rather than in a shell — an IDE launched from a desktop shortcut or Toolbox will not see a
variable exported in your shell profile.

### Running it

Place an `AGENT.MD` file in the root of each opened project. Its contents are used as the
assistant's system prompt. The chat cannot start if the file is missing or unreadable; changes
to the file take effect on the next request.
Use `${env:NAME}` in `AGENT.MD` to insert an environment variable from the IDE process, and
`${sys:property.name}` to insert a JVM system property. For example, `${sys:os.name}` and
`${sys:os.version}` provide the operating system name and version. Missing values leave their
placeholders unchanged. Only reference values you intend to send to the model.

`runIde` starts a separate sandbox IDE with the plugin installed. It does not touch your day-to-day
IDE or its settings.

```bash
$env:INTELIJ_AI_SETTINGS = "$HOME/.config/independent-ai-plugin-settings.json"
./gradlew runIde

```
### Run db to log all the requests

```bash
docker run -d --name ai-usage -e MYSQL_ROOT_PASSWORD=secret -p 3306:3306 mysql:9
```

### Attach a web page

Click **Attach web page** in the chat composer and paste a public HTTPS URL. The page's extracted text is added as an attachment to your next message. Pages requiring a login are not supported. The fetcher does not execute JavaScript; downloads are limited to 2 MB and extracted text to 55,000 characters.

Select code in the editor and right-click to open it in a new chat or a sub-chat of the current
conversation. The selection is attached to the new chat; add a message before sending it. A
sub-chat requires an existing conversation and appears beneath it in chat history after its first
message. Use the back button in the sub-chat to return to its parent.

To let the assistant fetch pages itself, enable `web_fetch` in the chat's tools. It returns the extracted text as a tool result.
### Web search with Tavily

Add `"tavily": { "token": "your-tavily-api-key" }` to the top-level JSON configuration, then enable `web_serch` in the plugin's tool settings or conversation tools. The token can alternatively reference an environment variable, for example `"$TAVILY_API_KEY"`. Search queries are sent to Tavily and may consume Tavily credits.

### MCP servers

Add an `mcpServers` object alongside `providers` in the JSON file named by
`INTELIJ_AI_SETTINGS`. For example, GitHub's remote server can use a personal access token:

```json
"mcpServers": {
  "github": {
    "url": "https://api.githubcopilot.com/mcp/",
    "headers": { "Authorization": "Bearer ${env:GITHUB_PAT}" },
    "tools": ["get_me", "get_commit"]
  }
}
```

Set `GITHUB_PAT` in the IDE's environment before starting it. Keep the surrounding JSON object
and its existing `providers` section; the example is one property, not a complete file.
The chat's tool selector lists connected MCP tools. Changes to the configuration are picked up
when tools are next requested. Connection and configuration errors are recorded in the IDE log.
When a server's `tools` array is present, only those tools are exposed and they are enabled by
default. Omit it to expose all tools, which start disabled unless named in
`conversation-defaults.mcp-tools`. That conversation setting overrides server defaults. Changes in the chat
tool selector are remembered as the project's MCP defaults until the project closes; chats with
their own saved selections keep those selections. Local servers can instead specify `command`,
`args`, and `env`.

An agent can choose MCP tools separately from its built-in `tools` policy. Add an entry to
the top-level `agents` array, for example:

```json
{
  "name": "github-agent",
  "description": "Works with GitHub repositories, issues, and pull requests.",
  "prompt": "Help with GitHub repositories, issues, and pull requests. Review changes and ask before consequential actions.",
  "mcp-tools": ["github/*"]
}
```

`github/*` selects every tool offered by the server named `github`; `*` selects all MCP servers,
and a qualified tool name selects one tool. An empty array selects none. Omitting `mcp-tools`
inherits the normal tool policy. The chat's tool selector can override the agent's selection.

When the usage database is enabled, actual Tavily requests are recorded in `tavily_requests` with the query, conversation and tool identifiers, HTTP status, duration, error type, and response body in a JSON column (up to one million characters). Non-JSON or truncated responses are stored as JSON strings. The API token is not recorded. Agent tool calls are also recorded in `model_tool_calls`. Recorded requests do not report billed credits or cost.

Set `conversation-defaults.max-tool-output-tokens` in the JSON configuration to control the per-tool-result token limit (default 500). A limit of 0 requires approval for any result with tokens. Set `conversation-defaults.check-tool-output-tokens` to `false` to disable the check entirely; it defaults to `true`.
