# Seadanse for AI agents

Create videos with your [Seadanse](https://seadanse.com) account from Claude, Claude Code, Codex, Cursor and other apps that support MCP. Describe a scene or start from a picture, approve the credit cost, and get the finished MP4.

Seadanse is an independent service. It runs the Seedance 2.5 and Seedance 2.0 Mini video models, which are made by ByteDance.

## Connect

The MCP server address is `https://mcp.seadanse.com/mcp`. You sign in on seadanse.com in your browser, with no key to copy. The steps for each app are on [seadanse.com/mcp](https://seadanse.com/mcp).

| App | How |
| --- | --- |
| Claude | **Customize → Connectors → Add custom connector**, then paste the address |
| Claude Code | `claude mcp add --transport http seadanse https://mcp.seadanse.com/mcp` |
| Codex | `codex mcp add seadanse --url https://mcp.seadanse.com/mcp`, then `codex mcp login seadanse` |
| Cursor and others | [Setup steps](skills/seadanse-video/references/connect.md) |

## Install the skill

The skill teaches your agent the whole workflow: choose settings, price the video, ask you, submit once and collect the file.

```sh
npx skills add opensource-works/seadanse
```

In Claude Code you can install the skill and the server together:

```text
/plugin marketplace add opensource-works/seadanse
/plugin install seadanse@seadanse
```

## Try it

- "Turn `./portrait.jpg` into a 5-second vertical video with Seadanse. She turns to the camera and smiles."
- "Price an 8-second 720p Seadanse video of a rainy street at night."
- "Find a Seadanse trend effect for two people."

## Tools

| Tool | What it does | Spends credits |
| --- | --- | --- |
| `get_account` | Credit balance and eligibility | No |
| `list_models` | Models, resolutions and lengths | No |
| `estimate_cost` | Price of a video | No |
| `search_effects` | Finds trend effect pages | No |
| `create_image_upload` | Prepares an upload for a local image | No |
| `import_image_from_url` | Copies a public image into your account | No |
| `generate_video` | Starts a video, up to the limit you approve | Yes |
| `get_video` | Status, and the watch page or download link | No |

New Seadanse accounts get 40 free credits, and videos start at 24. Until the account's first purchase, a video carries a watermark and `get_video` returns a page to watch it on. After a purchase it returns a download link.

## What is sent

The server receives the prompts, settings, images and image addresses that your agent passes to a tool. It does not receive the rest of your conversation. See the [privacy policy](https://seadanse.com/privacy).

## Help

Email [support@seadanse.com](mailto:support@seadanse.com). Licensed under [MIT](LICENSE).
