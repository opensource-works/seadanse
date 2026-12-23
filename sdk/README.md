# Seadanse SDKs

Official clients for the [Seadanse API](https://seadanse.com/developers/api-guide.md).

| Language | Package | Source |
| --- | --- | --- |
| JavaScript, TypeScript | [`seadanse` on npm](https://www.npmjs.com/package/seadanse) | [`node/`](./node) |
| Python | [`seadanse` on PyPI](https://pypi.org/project/seadanse/) | [`python/`](./python) |

## Release

Both packages share one version number.

1. Set the version in `node/package.json`, `node/package-lock.json`, `node/src/version.ts` and `python/src/seadanse/_version.py`.
2. Merge to `main`, then push the tag `sdk-v<version>`, for example `sdk-v0.1.1`.

[`publish-sdk.yml`](../.github/workflows/publish-sdk.yml) checks that the tag matches the four files, runs the tests and publishes to npm and PyPI. It signs in with GitHub's own identity (trusted publishing), so the repository holds no publishing token.
