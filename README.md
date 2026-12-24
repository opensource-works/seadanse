<p align="center">
  <a href="https://seadanse.com/?utm_source=github&utm_medium=readme">
    <img src="https://seadanse.com/og.png" alt="Seadanse — Seedance 2.5 AI video maker" width="800" />
  </a>
</p>

<h1 align="center">Seadanse</h1>

<p align="center">
  Make AI videos from a text prompt or your own photos:<br/>
  in the browser, from your AI assistant, or from your code.
</p>

<p align="center">
  <a href="https://seadanse.com/?utm_source=github&utm_medium=readme"><b>🌐 Try it → seadanse.com</b></a>
</p>

<p align="center">
  <a href="https://www.npmjs.com/package/seadanse"><img src="https://img.shields.io/npm/v/seadanse?style=flat-square&label=npm" alt="seadanse on npm" /></a>
  <a href="https://pypi.org/project/seadanse/"><img src="https://img.shields.io/pypi/v/seadanse?style=flat-square&label=PyPI" alt="seadanse on PyPI" /></a>
  <a href="./plugins/seadanse"><img src="https://img.shields.io/badge/MCP-server-6E56CF?style=flat-square" alt="Seadanse MCP server" /></a>
  <a href="https://seadanse.com/prompts?utm_source=github&utm_medium=readme"><img src="https://img.shields.io/badge/Prompt%20library-open-1F6FEB?style=flat-square" alt="Prompt library" /></a>
</p>

<p align="center"><b>English</b> | <a href="README.zh-CN.md">简体中文</a></p>

---

## What Seadanse is

[Seadanse](https://seadanse.com/?utm_source=github&utm_medium=readme) is a web service that makes videos and images with AI. It runs Seedance 2.5, ByteDance's audio-video model, next to other video and image models, with one credit balance for all of them. Seadanse is an independent service and is not made by ByteDance.

This repository holds what you need to use Seadanse outside the browser.

## Use it from Claude, ChatGPT, Codex or Cursor

Seadanse has a remote MCP server. Your assistant can price a video, start it from a prompt or a picture, and hand you the finished MP4.

```text
https://mcp.seadanse.com/mcp
```

| App | How to connect |
| --- | --- |
| Claude (web, desktop, mobile) | **Customize → Connectors → Add custom connector**, then paste the address |
| Claude Code | `claude mcp add --transport http seadanse https://mcp.seadanse.com/mcp` |
| Codex | `codex mcp add seadanse --url https://mcp.seadanse.com/mcp`, then `codex mcp login seadanse` |
| Cursor, ChatGPT and others | [Setup steps](./plugins/seadanse/skills/seadanse-video/references/connect.md) |

Step-by-step setup for each app is on [seadanse.com/mcp](https://seadanse.com/mcp?utm_source=github&utm_medium=readme).

You sign in on seadanse.com and approve the connection. Videos use the credits in your own account, and you can remove an app at any time under **Settings → Security**.

To also teach your agent the whole workflow, add the skill:

```sh
npx skills add opensource-works/seadanse
```

More: [plugin, skill and tool list](./plugins/seadanse).

## Use it from your code

```sh
npm install seadanse                                    # JavaScript and TypeScript
deno add jsr:@seadanse/seadanse                         # Deno, from JSR
pip install seadanse                                    # Python
go get github.com/opensource-works/seadanse/sdk/go      # Go
composer require seadanse/seadanse                      # PHP
```

For Java and Kotlin, add [`com.seadanse:seadanse`](https://central.sonatype.com/artifact/com.seadanse/seadanse) from Maven Central. The [Maven and Gradle lines](./sdk/java#install) are in its README.

Every client uploads a starting image, submits the video, waits for it and downloads the MP4. Source and examples: [`sdk/node`](./sdk/node), [`sdk/python`](./sdk/python), [`sdk/go`](./sdk/go), [`sdk/java`](./sdk/java) and [`seadanse-php`](https://github.com/opensource-works/seadanse-php). The HTTP API is described in the [API guide](https://seadanse.com/developers/api-guide.md) and as [OpenAPI](https://seadanse.com/developers/openapi.json).

## Use it in the browser

- [Text to video](https://seadanse.com/text-to-video-ai?utm_source=github&utm_medium=readme) and [image to video](https://seadanse.com/image-to-video-ai?utm_source=github&utm_medium=readme)
- [Video effects](https://seadanse.com/video-effects?utm_source=github&utm_medium=readme): put your own photo into a trend
- [Video models](https://seadanse.com/video-models?utm_source=github&utm_medium=readme) and [image models](https://seadanse.com/image-models?utm_source=github&utm_medium=readme)
- [Video tools](https://seadanse.com/video-tools?utm_source=github&utm_medium=readme) and [image tools](https://seadanse.com/image-tools?utm_source=github&utm_medium=readme)

Credits come in one-time packs or with a plan. Current prices are on [seadanse.com/pricing](https://seadanse.com/pricing?utm_source=github&utm_medium=readme).

## Prompt library

- [seadanse.com/prompts](https://seadanse.com/prompts?utm_source=github&utm_medium=readme): public clips with the prompt behind them, credited to their authors
- [awesome-seedance-prompts](https://github.com/opensource-works/awesome-seedance-prompts): Seedance prompts as Markdown
- [awesome-minimax-h3-prompts](https://github.com/opensource-works/awesome-minimax-h3-prompts): prompts for Hailuo 3

## Help

Write to [support@seadanse.com](mailto:support@seadanse.com). For a bug in the SDKs, the plugin or the skill, [open an issue](https://github.com/opensource-works/seadanse/issues). Never post an API key there.

The code in this repository is under the [MIT license](./LICENSE).
