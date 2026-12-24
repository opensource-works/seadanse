# Seadanse SDKs

Official clients for the [Seadanse API](https://seadanse.com/developers/api-guide.md).

| Language | Package | Source |
| --- | --- | --- |
| JavaScript, TypeScript | [`seadanse` on npm](https://www.npmjs.com/package/seadanse), [`@seadanse/seadanse` on JSR](https://jsr.io/@seadanse/seadanse) | [`node/`](./node) |
| Python | [`seadanse` on PyPI](https://pypi.org/project/seadanse/) | [`python/`](./python) |
| Go | [`sdk/go` on pkg.go.dev](https://pkg.go.dev/github.com/opensource-works/seadanse/sdk/go) | [`go/`](./go) |
| Java, Kotlin | [`com.seadanse:seadanse` on Maven Central](https://central.sonatype.com/artifact/com.seadanse/seadanse) | [`java/`](./java) |
| PHP | [`seadanse/seadanse` on Packagist](https://packagist.org/packages/seadanse/seadanse) | [`seadanse-php`](https://github.com/opensource-works/seadanse-php) |

## Release

All packages share one version number.

1. Set the version in these files. [`publish-sdk.yml`](../.github/workflows/publish-sdk.yml) checks that they agree:
   - `node/package.json`, `node/package-lock.json`, `node/jsr.json` and `node/src/version.ts`
   - `python/src/seadanse/_version.py`
   - `go/version.go`
   - `java/pom.xml`, `java/README.md` and `java/src/main/java/com/seadanse/Seadanse.java`
2. Merge to `main`.
3. Push the tag `sdk-v<version>`, for example `sdk-v0.1.2`. The workflow runs the tests and publishes to npm, PyPI and JSR. It signs in with GitHub's own identity (trusted publishing), so the repository holds no publishing token.
4. Push the tag `sdk/go/v<version>` on the same commit. That is the Go release; a published Go version cannot be changed.
5. In `java/`, run `mvn -P release deploy` on a machine that holds the signing key, then press Publish on [central.sonatype.com](https://central.sonatype.com/publishing/deployments).
6. In [`seadanse-php`](https://github.com/opensource-works/seadanse-php), set the same version and push the tag `v<version>`. Packagist picks it up by itself.
