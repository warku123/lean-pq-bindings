Node.js bindings for [leanVM](https://github.com/leanEthereum/leanVM)'s post-quantum signatures,
leanXMSS and leanSPHINCS, their recursive aggregation into one proof and the consensus VRF tree. Implemented with Rust and `napi-rs`
over the safe `lean-pq` Rust crate; they do not use the repository's C bridge.

- **leanXMSS** is stateful: a key signs at `2^32` leaf indices; never sign two different messages
  at the same leaf index.
- **leanSPHINCS** is stateless: a key signs at most 130,687 messages, and signing is
  deterministic.
- **VRF** is the consensus VRF tree.

Public keys and messages are 40-byte `Buffer`s; signatures are `Buffer`s of 2264 (leanXMSS) or
6772 (leanSPHINCS) bytes. Key generation, signing, setup, aggregation, and aggregate decoding
return Promises so their native work does not block the JavaScript event loop.

## Install

<!-- x-release-please-start-version -->
```sh
npm install @kevaundray/lean-pq@0.11.1
```
<!-- x-release-please-end -->

npm installs a prebuilt binary through a per-platform optional dependency, so installing needs
no Rust toolchain. Prebuilt binaries cover Node.js 18.17 or later on:

| Platform                 | Package                              |
| ------------------------ | ------------------------------------ |
| Linux x64, glibc 2.17+   | `@kevaundray/lean-pq-linux-x64-gnu`    |
| Linux arm64, glibc 2.17+ | `@kevaundray/lean-pq-linux-arm64-gnu`  |
| Linux x64, musl          | `@kevaundray/lean-pq-linux-x64-musl`   |
| Linux arm64, musl        | `@kevaundray/lean-pq-linux-arm64-musl` |
| macOS x64                | `@kevaundray/lean-pq-darwin-x64`       |
| macOS arm64              | `@kevaundray/lean-pq-darwin-arm64`     |
| Windows x64              | `@kevaundray/lean-pq-win32-x64-msvc`   |

The x64 binaries require a CPU with AVX2 and PCLMULQDQ. The Windows binary links the C runtime
statically, so it needs no Visual C++ redistributable. Installing with `--omit=optional` or
`--no-optional` skips the binary and leaves the package unable to load.

## Sign and verify

```js
const lpq = require('@kevaundray/lean-pq') // or: import * as lpq from '@kevaundray/lean-pq'

async function main() {
  const message = Buffer.alloc(40, 0x42)

  // A testnet key: XmssSecretKey.fromSeed(seed) and XmssSecretKey.generate() are the specification's.
  const xmssKey = await lpq.XmssSecretKey.fromSeedPruned(Buffer.alloc(32, 1), 0, 1023)
  const xmssSig = await xmssKey.sign(message, 7) // at leaf index 7
  lpq.xmssVerify(xmssKey.publicKey, message, xmssSig) // throws if invalid

  const sphincsKey = await lpq.SphincsSecretKey.fromSeed(Buffer.alloc(32, 2))
  const sphincsSig = await sphincsKey.sign(message)
  lpq.sphincsVerify(sphincsKey.publicKey, message, sphincsSig)
}

main()
```

Examples below use `await` inside such an async function, or at the top level of an ES module. Named imports work: `import { aggregate, XmssSecretKey } from '@kevaundray/lean-pq'`.

- Public keys and messages are 40-byte `Buffer`s; signatures are 2264 (leanXMSS) or 6772 (leanSPHINCS) bytes. A leanXMSS signature's first four bytes are its leaf index, little-endian.
- An invalid argument to any Promise-returning call rejects it; it never throws.
- Creating a key, `sign`, `setup`, `warmMemory`, `aggregate` and `Aggregate.fromBytes` return Promises and run off the event loop; `xmssVerify` and `sphincsVerify` are synchronous.
- If the operating system cannot supply randomness, `XmssSecretKey.generate()` and `SphincsSecretKey.generate()` reject their Promises.
- leanXMSS is stateful: a key has `2^32` leaf indices, and must never sign two messages at the same one. Persist a high-water leaf index next to the key and advance it before publishing a signature.
- Building a leanXMSS key (`generate`, `fromSeed`, `fromBytes`) hashes all `2^32` one-time keys, which takes hours on one core: build it once and keep its cache (below). The build runs on one thread and can be neither interrupted nor resumed; building the cache in parts, on several threads and with checkpoints, is a coming addition.
- `XmssSecretKey.fromSeedPruned(seed, first, last)` builds a key over the leaf indices `first` to `last` only, both included, for testnets and custom setups as in the example: its public key is not the specification's, so keep the range with the seed. An empty range and a leaf index outside the range reject.
- leanSPHINCS is stateless and deterministic: a key signs at most 130,687 messages. Building a key (`generate`, `fromSeed`, `fromBytes`) hashes the first `2^10` one-time keys of the top tree, about 629 thousand Keccak permutations, on one thread. The key keeps them, so `sign` hashes only what the signature needs.
- `toBytes()` is the key's 32-byte seed, which is secret, so `fromBytes` rebuilds the specification's key. Restore a pruned leanXMSS key with `fromSeedPruned` and its range, or from its cache.
- `cacheToBytes()` returns a leanXMSS key's cache, which is not secret: its range and the lowest level of its tree the key stores (80 MiB for the specification's key). `XmssSecretKey.fromCacheBytes(seed, publicKey, cache)` loads the key, pruned or not, from it instead of building the tree again, checking it against the public key. Pass the authentic public key, never a copy stored beside the cache: the check does not tie the root to the seed, and a forged root makes the key sign again at a one-time key it already used.

## VRF

```js
// A testnet range: VrfKey.fromSeed(seed) is the whole tree.
const vrfKey = await lpq.VrfKey.fromSeedPruned(Buffer.alloc(32, 3), 1000, 1999)
const root = vrfKey.root()
lpq.vrfVerify(root, 1500, vrfKey.proof(1500)) // throws if invalid
```

A key is a 32-byte seed. `VrfKey.fromSeed(seed)` builds the key over the full tree, whose root depends on the seed alone; it hashes all `2^32` slots, which is slow, so keep its cache (below). `VrfKey.fromSeedPruned(seed, first, last)` builds a key over the slots `first` to `last` only, both included, for testnets as in the example: its root is not the full tree's, so keep the range with the seed. A key keeps its tree from one cached layer of about `sqrt(R)` nodes up to the root, for `R` slots. A proof rebuilds the slot's subtree below that layer: about `2 sqrt(R)` permutations, plus at most 302 for each batch of 1024 secrets in that subtree. A proof is 1320 bytes: the slot's 40-byte secret, then its leaf's 32 40-byte siblings, which reveal no other secret. Building returns a Promise, which rejects for an empty range; `proof` throws for a slot outside the range. `vrfVerify` takes the slot as a number up to `Number.MAX_SAFE_INTEGER`.

`cacheToBytes()` encodes the key's cache, its range and cached layer (about `40 sqrt(R)` bytes, no secret), and `VrfKey.fromCacheBytes(seed, root, cache)` rebuilds the key from its seed and that cache without hashing the range. It returns a Promise, which rejects if the cache is malformed or does not lead to `root`.

## Aggregate

```js
const leaf = await lpq.aggregate({
  xmss: [{ publicKey: xmssKey.publicKey, message, signature: xmssSig }],
  sphincs: [{ publicKey: sphincsKey.publicKey, message, signature: sphincsSig }],
})
const root = await lpq.aggregate({ children: [leaf] })
const proof = root.toBytes()

const received = await lpq.Aggregate.fromBytes(proof, { xmss: root.xmssClaims, sphincs: root.sphincsClaims })
```

- `aggregate({ children, xmss, sphincs })` verifies raw signatures before proving and takes at most 16 children. The result proves the union of their claims, or with `only: { xmss, sphincs }` exactly those claims, in any order, each one the inputs cover; an omitted list means none.
- `toBytes()` is the proof alone: send the claims alongside it, or let the receiver rebuild them.
- `Aggregate.fromBytes(data, { xmss, sphincs })` accepts exactly those `{ publicKey, message }` claims, in any order, and rejects otherwise; an omitted list means none. `xmssClaims` and `sphincsClaims` are sorted.
- `setup` rejects if the prover already runs with another thread count. See [Proving](../../README.md#proving).

## Development

Install Node.js 18.17 or later and Rust, then run:

```sh
cd bindings/node
npm ci
npm run build
npm test
```

`npm run build` compiles in release mode; debug builds of leanVM prove roughly 30x slower.

`npm/` holds the per-platform package manifests. `napi create-npm-dirs` generates them from
`package.json`'s `napi.targets`; rerun it and commit the result after changing the targets.

## Releasing

Each `vX.Y.Z` release tag publishes `@kevaundray/lean-pq` and every platform package at version
`X.Y.Z` from `.github/workflows/release.yml`, independently of the PyPI publish:

1. `node-build` stamps the version and builds one addon per target.
2. `node-package` fills the platform packages, sets the root package's `optionalDependencies` with
   `napi pre-publish --skip-optional-publish`, and packs every tarball.
3. `node-test` installs the root and platform tarball on each platform and signs, verifies and
   aggregates through them (`scripts/install-check.sh`).
4. `node-publish` publishes the platform packages, then the root package, with npm trusted
   publishing. npm adds provenance automatically. Versions already on npm are skipped, so a
   failed run can be re-dispatched on the same tag: `gh workflow run release.yml --ref vX.Y.Z`.

CI checks the packaging without publishing: it packs the root and Linux x64 packages, installs both
tarballs into a fresh project, and runs `scripts/smoke.js` against them. To run it locally after
`npm run build`:

```sh
pack=$(mktemp -d)
cp lean_pq_node.linux-x64-gnu.node npm/linux-x64-gnu/
npm pack --ignore-scripts --pack-destination "$pack"
npm pack --ignore-scripts --pack-destination "$pack" ./npm/linux-x64-gnu
sh scripts/install-check.sh "$pack/kevaundray-lean-pq-0.0.0-dev.tgz" \
  "$pack/kevaundray-lean-pq-linux-x64-gnu-0.0.0-dev.tgz" --aggregate
```

### One-time npm setup

npm can attach a trusted publisher only to a package that already exists, so the first release
publishes the eight packages with a short-lived token, and later releases use trusted publishing.
A platform package added later, such as `@kevaundray/lean-pq-win32-x64-msvc`, goes through the
same steps on the first release that includes it; `node-package` warns about every package not
yet on npm.

1. From the npm account that owns the `@kevaundray` scope, create a **granular access token** on
   npmjs.com (**Access Tokens → Generate New Token → Granular Access Token**) with read and write
   access to packages, a short expiry such as 7 days, and no other permissions. If your account
   requires two-factor authentication for publishing, allow the token to bypass it; CI cannot
   answer a 2FA prompt.
2. Store it as a repository secret:

   ```sh
   gh secret set NPM_TOKEN -R ethereum/lean-pq-bindings
   ```

3. Cut a release. `node-publish` tries trusted publishing first, falls back to the token, and
   publishes `@kevaundray/lean-pq` and the seven platform packages with provenance.
4. Add a trusted publisher to each of the eight packages, on npmjs.com under the package's
   **Settings → Trusted publishing**, or with npm 11.15 or later:

   ```sh
   npm trust github <package> --repo ethereum/lean-pq-bindings --file release.yml --env npm --allow-publish --yes
   ```

   The fields are repository `ethereum/lean-pq-bindings`, workflow `release.yml`, environment
   `npm`, with `npm publish` allowed.
5. Delete the secret and revoke the token, then set each package's **Settings → Publishing
   access** to "Require two-factor authentication and disallow tokens":

   ```sh
   gh secret delete NPM_TOKEN -R ethereum/lean-pq-bindings
   ```
