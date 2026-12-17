# lean-pq Nim bindings

Nim bindings for [leanVM](https://github.com/leanEthereum/leanVM)'s post-quantum signatures,
their zkVM-backed recursive aggregation and the consensus VRF tree:

- **leanXMSS**: stateful. A key signs at `2^32` leaf indices; never sign two different messages
  at the same leaf index.
- **leanSPHINCS**: stateless. A key signs at most `2^30` messages; signing is deterministic.
- **VRF**: the consensus VRF tree.

The bindings follow the [Status Nim style guide](https://status-im.github.io/nim-style-guide/).
Every module is `{.push raises: [], gcsafe.}`, fallible calls return `Result[T, string]` from
[`results`](https://github.com/arnetheduck/nim-results), and verification returns `bool`. They
build with Nim 2.2.12 or newer under both `--mm:refc` and `--mm:orc`, and the tests compile with
`--styleCheck:error` and a strict `warningAsError` and `hintAsError` set.

Public keys and messages are `array[32, byte]`; signatures are `array[1556, byte]` (leanXMSS) and
`array[7740, byte]` (leanSPHINCS). `XmssSecretKey`, `SphincsSecretKey`, `LeanPqVrfKey` and `LeanPqAggregate` are references to
native handles. The garbage collector frees each handle once nothing refers to it,
and `close` frees it at once; every later call on a closed value returns an error.

The binding links a target-matched static `liblean_pq_native.a` produced by the shared Rust bridge.
Release packages bundle it for Linux x86_64 and aarch64 (glibc), macOS (universal), and Windows
x86_64 (MinGW-w64 gcc, Nim's default Windows compiler). The archive is an implementation detail of
this binding, not a public C API.

## Install

Each release tags `bindings/nim/v<version>`: a commit that holds only this package with the native
archives built in, so installing needs no Rust toolchain. Nim 2.2.12 or newer, with Nimble:

<!-- x-release-please-start-version -->
```nim
requires "https://github.com/ethereum/lean-pq-bindings#bindings/nim/v0.11.1"
```
<!-- x-release-please-end -->

or, from the command line:

<!-- x-release-please-start-version -->
```sh
nimble install "https://github.com/ethereum/lean-pq-bindings#bindings/nim/v0.11.1"
```
<!-- x-release-please-end -->

Name the tag: the repository's plain `vX.Y.Z` tags are not Nimble packages.

With [nimbus-build-system](https://github.com/status-im/nimbus-build-system), vendor the same tag
as a submodule; `lean_pq.nim` sits at the package root, so the generated
`--path` entry is all `import lean_pq` needs:

<!-- x-release-please-start-version -->
```sh
git submodule add https://github.com/ethereum/lean-pq-bindings vendor/nim-lean-pq
git -C vendor/nim-lean-pq checkout bindings/nim/v0.11.1
```
<!-- x-release-please-end -->

The package depends on `results`.

The package picks the bundled archive for the build target. For any other target, build
`liblean_pq_native.a` yourself and pass its directory with `-d:leanPqNativeDir=DIR`. On Windows the
bundled archive targets the GNU ABI; the MSVC compiler (`--cc:vcc`) is not supported.

## Build from this repository

Stage the static archive for your platform in the directory the package links from, then run the
tests, which build with both memory managers. On Linux x86_64:

```sh
rustup target add x86_64-unknown-linux-gnu
cargo install cargo-zigbuild --locked
sh bindings/native/scripts/stage-static.sh x86_64-unknown-linux-gnu bindings/nim/native/x86_64-linux-gnu
cd bindings/nim
nimble test
```

`stage-static.sh` needs [Zig](https://ziglang.org/) 0.15.2 for `cargo-zigbuild`. Each platform
stages its archive from one Rust target:

| Rust target | Package directory |
| --- | --- |
| `x86_64-unknown-linux-gnu` | `native/x86_64-linux-gnu` |
| `aarch64-unknown-linux-gnu` | `native/aarch64-linux-gnu` |
| `universal2-apple-darwin` (on macOS) | `native/universal-macos` |
| `x86_64-pc-windows-gnu` | `native/x86_64-windows-gnu` |

The aggregation test proves recursively: expect seconds per proof and about 1.6 GB of memory.
`scripts/assemble-package.sh` builds the tagged package from the release archives, and
`scripts/consumer-smoke.sh` proves it works as a Nimble dependency without Rust.

## Example

```nim
import lean_pq

proc main() =
  var
    message: LeanPqMessage
    seed: LeanPqSeed
  message[0] = 0x42
  seed[0] = 0x01

  let
    xmssKey = XmssSecretKey.fromSeedPruned(seed, 0, 1023).expect("key") # a testnet key: fromSeed(seed) is the specification's
    xmssPublicKey = xmssKey.publicKey().expect("public key")
    xmssSignature = xmssKey.sign(message, 7).expect("signature")
  doAssert xmssVerify(xmssPublicKey, message, xmssSignature)

  let
    sphincsKey = SphincsSecretKey.generate().expect("key")
    sphincsPublicKey = sphincsKey.publicKey().expect("public key")
    sphincsSignature = sphincsKey.sign(message).expect("signature")
  doAssert sphincsVerify(sphincsPublicKey, message, sphincsSignature)

  seed[0] = 0x03
  let
    vrfKey = VrfKey.initPruned(seed, 1000, 2000).expect("key") # a testnet range: VrfKey.init(seed) is the whole tree
    vrfRoot = vrfKey.root().expect("root")
  doAssert vrfVerify(vrfRoot, 1500, vrfKey.proof(1500).expect("proof"))

  # Handles are freed when collected; `close` frees them now.
  xmssKey.close()
  doAssert xmssKey.sign(message, 8).isErr()

main()
```

- leanXMSS keys are stateful: store your own leaf index next to `XmssSecretKey.toBytes()` and never sign two different messages at the same index.
- Building a leanXMSS key (`generate`, `fromSeed`, `fromBytes`) hashes all `2^32` one-time keys, which takes hours on one core: build it once and keep its cache (below). The build runs on one thread and can be neither interrupted nor resumed; building the cache in parts, on several threads and with checkpoints, is a coming addition.
- `XmssSecretKey.fromSeedPruned(seed, first, last)` builds a key over the leaf indices `first .. last` only, both included, for testnets and custom setups as in the example: its public key is not the specification's, so keep the range with the seed. An empty range and a leaf index outside the range are errors.
- leanSPHINCS keys are stateless and deterministic, and sign at most `2^30` messages.
- `toBytes()` is the key's 32-byte seed, which is secret, so `fromBytes` rebuilds the specification's key. Restore a pruned leanXMSS key with `fromSeedPruned` and its range, or from its cache.
- `XmssSecretKey.cacheToBytes()` returns the key's cache, which is not secret: its range and the lowest level of its tree the key stores (64 MiB for the specification's key). `XmssSecretKey.fromCacheBytes(seed, publicKey, cache)` loads the key, pruned or not, from it instead of building the tree again, checking it against the public key.
- Fallible calls return `Result[T, string]` from [`results`](https://github.com/arnetheduck/nim-results); verification returns `bool`. Modules are `{.push raises: [], gcsafe.}` and build under `--mm:refc` and `--mm:orc`.
- Every later call on a closed value returns an error. Do not `close` a value while another thread uses it.

## Aggregate

With the keys and signatures above:

```nim
let
  leaf = LeanPqAggregate.init(
    xmss = [XmssSignedMessage(
      publicKey: xmssPublicKey, message: message, signature: xmssSignature)],
    sphincs = [SphincsSignedMessage(
      publicKey: sphincsPublicKey, message: message, signature: sphincsSignature)],
  ).expect("leaf")
  root = LeanPqAggregate.init([leaf]).expect("root")
  encoded = root.toBytes().expect("bytes")
  received = LeanPqAggregate.fromBytes(
    encoded,
    [LeanPqClaim(publicKey: xmssPublicKey, message: message)],
    [LeanPqClaim(publicKey: sphincsPublicKey, message: message)],
  ).expect("verifies")
doAssert received.xmssClaims().expect("claims").len == 1
```

- `LeanPqAggregate.init` verifies raw signatures first and takes at most `MaxAggregateChildren` (16) children, which it neither consumes nor closes.
- `LeanPqAggregate.initOnly` takes the claims the result proves too, in any order; each must be one the inputs cover.
- `toBytes` is the proof alone: send the claims (`xmssClaims`, `sphincsClaims`) alongside it.
- `LeanPqAggregate.fromBytes` takes the claims in any order (a repeat counts once) and fails for any other set, so every `LeanPqAggregate` is proven.
- `leanPqSetup(threads)` fails if the prover already runs with another thread count. See [Proving](../../README.md#proving).
- A process forked after the prover started cannot aggregate.

## VRF

A key is a 32-byte seed. `VrfKey.init(seed)` builds the `pq` specification's key, whose root, `compute_vrf_root(seed)`, depends on the seed alone; it hashes all `2^31` slots, which is slow, so keep its cache (below). `VrfKey.initPruned(seed, start, stop)` builds a key over the slots `start ..< stop` only, for testnets as in the example: its root is not the specification's, so keep the range with the seed. A proof costs about `3 sqrt(R)` hashes for `R` slots. A proof is 1024 bytes: the slot's secret, then its leaf's 31 siblings, which reveal no other secret. An empty range, a range past `2^31` and a slot outside the range return an error.

`cacheToBytes()` encodes the key's cache, its range and cached layer (about `32 sqrt(R)` bytes, no secret), and `VrfKey.fromCacheBytes(seed, root, cache)` rebuilds the key from its seed and that cache without hashing the range, failing if the cache does not lead to `root`.
