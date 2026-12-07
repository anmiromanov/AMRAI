# Release Checklist

Checklist for cutting an AMRAI release. Follow the steps in order and verify each box before publishing.

## Before the release

- [ ] `gradle.properties` `pluginVersion` matches the SemVer decision for this release.
- [ ] `CHANGELOG.md` has an entry for the new version with concrete, user-facing changes.
- [ ] The new version is compatible with `pluginSinceBuild = 262` and `pluginUntilBuild = 263.*`.
- [ ] The working tree contains only the changes intended for this release (no stray files, `.proxyai/`, `.tmp-tools/`, or `.mcp-memory/` artifacts).

## Build and tests

- [ ] `./gradlew build` completes without errors.
- [ ] Unit tests pass, including:
  - [ ] `OpenAICompatibleMessagePreparationTest`
  - [ ] `DeepSeekRequestSerializationTest`
  - [ ] `HistoryCompressionSanitizerTest`
  - [ ] `AgentMessageHistorySanitizerTest`
- [ ] DeepSeek integration tests pass against the mock server:
  - [ ] `DeepSeekAgentIntegrationTest`
  - [ ] `DeepSeekSseErrorIntegrationTest`
  - [ ] `CustomOpenAINonStreamingChatIntegrationTest`

## Manual smoke test (real DeepSeek key)

- [ ] Chat completes with `deepseek-flash`.
- [ ] Agent mode runs a multi-step tool loop without HTTP 400.
- [ ] Agent mode survives a history compression and continues the tool loop.
- [ ] A rejected request surfaces the provider's error message (not the generic SSE text).
- [ ] Code completion via `/beta/completions` returns a valid snippet.

## Provider regressions

- [ ] Custom OpenAI (non-DeepSeek) chat/agent still works.
- [ ] Google and OpenAI providers are unaffected by the shared history preparation.

## Publish

- [ ] Build the plugin artifact with `./gradlew buildPlugin`.
- [ ] Verify the artifact installs on IntelliJ 2026.3 (262) and 2026.4 (263).
- [ ] Upload to the Marketplace and tag the release commit.
