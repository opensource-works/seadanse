<p align="center">
  <a href="https://seadanse.com/?utm_source=github&utm_medium=readme">
    <img src="https://seadanse.com/og.png" alt="Seadanse — Seedance 2.5 AI 视频生成" width="800" />
  </a>
</p>

<h1 align="center">Seadanse</h1>

<p align="center">
  用一句话或自己的照片生成 AI 视频：<br/>
  可以在浏览器里用，也可以在 AI 助手里用，或者写进自己的代码。
</p>

<p align="center">
  <a href="https://seadanse.com/?utm_source=github&utm_medium=readme"><b>🌐 立即体验 → seadanse.com</b></a>
</p>

<p align="center">
  <a href="https://www.npmjs.com/package/seadanse"><img src="https://img.shields.io/npm/v/seadanse?style=flat-square&label=npm" alt="npm 上的 seadanse" /></a>
  <a href="https://pypi.org/project/seadanse/"><img src="https://img.shields.io/pypi/v/seadanse?style=flat-square&label=PyPI" alt="PyPI 上的 seadanse" /></a>
  <a href="./plugins/seadanse"><img src="https://img.shields.io/badge/MCP-server-6E56CF?style=flat-square" alt="Seadanse MCP 服务" /></a>
  <a href="https://seadanse.com/prompts?utm_source=github&utm_medium=readme"><img src="https://img.shields.io/badge/%E6%8F%90%E7%A4%BA%E8%AF%8D%E5%BA%93-%E6%89%93%E5%BC%80-1F6FEB?style=flat-square" alt="提示词库" /></a>
</p>

<p align="center"><a href="README.md">English</a> | <b>简体中文</b></p>

---

## Seadanse 是什么

[Seadanse](https://seadanse.com/?utm_source=github&utm_medium=readme) 是一个用 AI 生成视频和图片的网站。站里有字节跳动的音视频模型 Seedance 2.5，也有其他视频和图像模型，共用一份积分。Seadanse 是独立运营的服务，不是字节跳动的产品。

这个仓库放的是在浏览器以外使用 Seadanse 需要的东西。

## 在 Claude、ChatGPT、Codex、Cursor 里用

Seadanse 提供远程 MCP 服务（让 AI 助手直接操作网站功能的接口）。连上以后，助手可以帮你估算积分、用文字或图片生成视频，再把做好的 MP4 交给你。

```text
https://mcp.seadanse.com/mcp
```

| 应用 | 怎么连 |
| --- | --- |
| Claude（网页、桌面、手机） | **Customize → Connectors → Add custom connector**，粘贴上面的地址 |
| Claude Code | `claude mcp add --transport http seadanse https://mcp.seadanse.com/mcp` |
| Codex | 先运行 `codex mcp add seadanse --url https://mcp.seadanse.com/mcp`，再运行 `codex mcp login seadanse` |
| Cursor、ChatGPT 和其他应用 | [连接步骤（英文）](./plugins/seadanse/skills/seadanse-video/references/connect.md) |

每个应用的详细连接步骤见 [seadanse.com/mcp](https://seadanse.com/mcp?utm_source=github&utm_medium=readme)（英文）。

连接时在 seadanse.com 登录并点同意。生成视频用的是你自己账号里的积分，随时可以在 **Settings → Security** 里断开某个应用。

想让助手学会整套流程，再装上这个 skill：

```sh
npx skills add opensource-works/seadanse
```

更多内容见[插件、skill 和工具列表（英文）](./plugins/seadanse)。

## 写进自己的代码

```sh
npm install seadanse                                    # JavaScript 和 TypeScript
deno add jsr:@seadanse/seadanse                         # Deno，从 JSR 安装
pip install seadanse                                    # Python
go get github.com/opensource-works/seadanse/sdk/go      # Go
composer require seadanse/seadanse                      # PHP
```

Java 和 Kotlin 从 Maven Central 引入 [`com.seadanse:seadanse`](https://central.sonatype.com/artifact/com.seadanse/seadanse)，[Maven 和 Gradle 的写法](./sdk/java#install)在它的说明里。

每个包都能完成整个过程：上传起始图片、提交视频、等待完成、下载 MP4。源码和示例在 [`sdk/node`](./sdk/node)、[`sdk/python`](./sdk/python)、[`sdk/go`](./sdk/go)、[`sdk/java`](./sdk/java) 和 [`seadanse-php`](https://github.com/opensource-works/seadanse-php)。HTTP 接口见 [API 指南](https://seadanse.com/developers/api-guide.md)和 [OpenAPI 文件](https://seadanse.com/developers/openapi.json)。

## 在浏览器里用

- [文字生成视频](https://seadanse.com/text-to-video-ai?utm_source=github&utm_medium=readme)、[图片生成视频](https://seadanse.com/image-to-video-ai?utm_source=github&utm_medium=readme)
- [视频特效](https://seadanse.com/video-effects?utm_source=github&utm_medium=readme)：把自己的照片放进热门潮流
- [视频模型](https://seadanse.com/video-models?utm_source=github&utm_medium=readme)、[图像模型](https://seadanse.com/image-models?utm_source=github&utm_medium=readme)
- [视频工具](https://seadanse.com/video-tools?utm_source=github&utm_medium=readme)、[图片工具](https://seadanse.com/image-tools?utm_source=github&utm_medium=readme)

积分可以单独购买，也可以随套餐获得。最新价格见 [seadanse.com/pricing](https://seadanse.com/pricing?utm_source=github&utm_medium=readme)。

## 提示词库

- [seadanse.com/prompts](https://seadanse.com/prompts?utm_source=github&utm_medium=readme)：公开视频和背后的提示词，都注明作者
- [awesome-seedance-prompts](https://github.com/opensource-works/awesome-seedance-prompts)：Markdown 版 Seedance 提示词
- [awesome-minimax-h3-prompts](https://github.com/opensource-works/awesome-minimax-h3-prompts)：Hailuo 3 提示词

## 帮助

写信到 [support@seadanse.com](mailto:support@seadanse.com)。SDK、插件或 skill 有问题，请[提 issue](https://github.com/opensource-works/seadanse/issues)，不要在里面贴 API key。

本仓库的代码使用 [MIT 许可证](./LICENSE)。
