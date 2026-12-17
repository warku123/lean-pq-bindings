# lean-pq Go bindings

Go bindings for leanXMSS and leanSPHINCS signatures, their recursive aggregation and the VRF tree
from [leanVM](https://github.com/leanEthereum/leanVM), backed by a native Rust static archive linked into
the final program through cgo. The Go API uses normal Go values and `Close` methods; it does not
expose C pointers or the internal bridge ABI.

## Install

Each release tags `bindings/go/v<version>`: a commit holding only this module with the native
archives built in, so `go get` needs no Rust toolchain:

<!-- x-release-please-start-version -->
```sh
go get github.com/ethereum/lean-pq-bindings/bindings/go@v0.11.1
```
<!-- x-release-please-end -->

Requirements:

- Go 1.24 or newer with cgo enabled (`CGO_ENABLED=1`)
- A C compiler for the target platform: gcc or clang on Linux, the Xcode command line tools on
  macOS, and [MinGW-w64](https://www.mingw-w64.org/) gcc on PATH on Windows (cgo does not use
  MSVC)

Supported platforms:

| `GOOS`/`GOARCH` | Bundled archive |
| --- | --- |
| `linux/amd64` | `internal/native/linux_amd64` (glibc) |
| `linux/arm64` | `internal/native/linux_arm64` (glibc) |
| `darwin/amd64`, `darwin/arm64` | `internal/native/darwin_universal` |
| `windows/amd64` | `internal/native/windows_amd64` (MinGW-w64) |

Build tags select the archive and cgo links it into the final Go binary, so the program has no
runtime dependency on the bridge. The tagged commit is not on any branch: `main` holds no
archives, and building from a checkout of this repository needs the source build below.

## Source build and test

From the repository root, install [Zig](https://ziglang.org/) 0.15.2 and
[`cargo-zigbuild`](https://github.com/rust-cross/cargo-zigbuild), then stage the local Linux amd64
archive in the layout used by the Go package:

```sh
rustup target add x86_64-unknown-linux-gnu
cargo install cargo-zigbuild --locked
sh bindings/native/scripts/stage-static.sh x86_64-unknown-linux-gnu bindings/go/internal/native/linux_amd64
cd bindings/go
go test ./...
```

The aggregation test proves recursively: expect seconds per proof and about 1.6 GB of memory.

Each platform stages its archive from one Rust target:

| Rust target | Go native-asset directory |
| --- | --- |
| `x86_64-unknown-linux-gnu` | `linux_amd64` |
| `aarch64-unknown-linux-gnu` | `linux_arm64` |
| `universal2-apple-darwin` | `darwin_universal` |
| `x86_64-pc-windows-gnu` | `windows_amd64` |

The universal macOS build requires both `x86_64-apple-darwin` and
`aarch64-apple-darwin` Rust targets and runs on macOS so `cargo-zigbuild` can use the installed SDK.

`scripts/assemble-module.sh` builds the tagged module from the release archives, and
`scripts/consumer-smoke.sh` proves it works through `go get` without Rust.

## Example

```go
package main

import (
    "log"

    leanpq "github.com/ethereum/lean-pq-bindings/bindings/go"
)

func main() {
    message := [32]byte{0x42}

    // A testnet key: XmssSecretKeyFromSeed(seed) is the specification's.
    xmssKey, err := leanpq.XmssSecretKeyFromSeedPruned([32]byte{0x01}, 0, 1023)
    if err != nil {
        log.Fatal(err)
    }
    defer xmssKey.Close()
    xmssPublicKey, err := xmssKey.PublicKey()
    if err != nil {
        log.Fatal(err)
    }
    xmssSignature, err := xmssKey.Sign(message, 7)
    if err != nil {
        log.Fatal(err)
    }
    if err := leanpq.XmssVerify(xmssPublicKey, message, xmssSignature); err != nil {
        log.Fatal(err)
    }

    sphincsKey, err := leanpq.SphincsSecretKeyFromSeed([32]byte{0x02})
    if err != nil {
        log.Fatal(err)
    }
    defer sphincsKey.Close()
    sphincsPublicKey, err := sphincsKey.PublicKey()
    if err != nil {
        log.Fatal(err)
    }
    sphincsSignature, err := sphincsKey.Sign(message)
    if err != nil {
        log.Fatal(err)
    }
    if err := leanpq.SphincsVerify(sphincsPublicKey, message, sphincsSignature); err != nil {
        log.Fatal(err)
    }
    log.Print("signed and verified with leanXMSS and leanSPHINCS")
}
```

- leanXMSS keys are stateful: store your own leaf index next to `XmssSecretKey.Bytes()` and never sign two different messages at the same index.
- Building a leanXMSS key (`GenerateXmssSecretKey`, `XmssSecretKeyFromSeed`, `XmssSecretKeyFromBytes`) hashes all 2^32 one-time keys, which takes hours on one core: build it once and keep its cache (below). The build runs on one thread and can be neither interrupted nor resumed; building the cache in parts, on several threads and with checkpoints, is a coming addition.
- `XmssSecretKeyFromSeedPruned(seed, first, last)` builds a key over the leaf indices `first` to `last` only, both included, for testnets and custom setups as in the example: its public key is not the specification's, so keep the range with the seed. An empty range and a leaf index outside the range are errors.
- leanSPHINCS keys are stateless and deterministic, and sign at most 2^30 messages.
- `Bytes()` is the key's 32-byte seed, which is secret, so `XmssSecretKeyFromBytes` rebuilds the specification's key. Restore a pruned leanXMSS key with `XmssSecretKeyFromSeedPruned` and its range, or from its cache.
- `CacheBytes()` returns an `XmssSecretKey`'s cache, which is not secret: its range and the lowest level of its tree the key stores (64 MiB for the specification's key). `XmssSecretKeyFromCacheBytes(seed, publicKey, cache)` loads the key, pruned or not, from it instead of building the tree again, checking it against the public key.
- Copies of a key or an `Aggregate` share one native object: `Close` on any closes all.

## VRF

```go
vrfKey, err := leanpq.VrfKeyFromSeedPruned([32]byte{0x03}, 1000, 2000) // a testnet range: VrfKeyFromSeed(seed) is the whole tree
if err != nil {
    log.Fatal(err)
}
defer vrfKey.Close()
root, err := vrfKey.Root()
if err != nil {
    log.Fatal(err)
}
proof, err := vrfKey.Proof(1500)
if err != nil {
    log.Fatal(err)
}
if err := leanpq.VrfVerify(root, 1500, proof); err != nil {
    log.Fatal(err)
}
```

A key is a 32-byte seed. `VrfKeyFromSeed(seed)` builds the `pq` specification's key, whose root, `compute_vrf_root(seed)`, depends on the seed alone; it hashes all `2^31` slots, which is slow, so keep its cache (below). `VrfKeyFromSeedPruned(seed, start, end)` builds a key over the slots `[start, end)` only, for testnets as in the example: its root is not the specification's, so keep the range with the seed. A proof costs about `3 sqrt(R)` hashes for `R` slots. A proof is 1024 bytes: the slot's secret, then its leaf's 31 siblings, which reveal no other secret. An empty range, a range past `2^31` and a slot outside the range return an error.

`CacheBytes()` encodes the key's cache, its range and cached layer (about `32 sqrt(R)` bytes, no secret), and `VrfKeyFromCacheBytes(seed, root, cache)` rebuilds the key from its seed and that cache without hashing the range, failing if the cache does not lead to `root`.

## Aggregate

With the keys and signatures above:

```go
leaf, err := leanpq.AggregateSignatures(
    nil,
    []leanpq.XmssSignedMessage{{PublicKey: xmssPublicKey, Message: message, Signature: xmssSignature}},
    []leanpq.SphincsSignedMessage{{PublicKey: sphincsPublicKey, Message: message, Signature: sphincsSignature}},
)
if err != nil {
    log.Fatal(err)
}
defer leaf.Close()
root, err := leanpq.AggregateSignatures([]*leanpq.Aggregate{leaf}, nil, nil)
if err != nil {
    log.Fatal(err)
}
defer root.Close()

encoded, err := root.Bytes()
if err != nil {
    log.Fatal(err)
}
received, err := leanpq.AggregateFromBytes(
    encoded,
    []leanpq.Claim{{PublicKey: xmssPublicKey, Message: message}},
    []leanpq.Claim{{PublicKey: sphincsPublicKey, Message: message}},
)
if err != nil {
    log.Fatal(err)
}
defer received.Close()
```

- `AggregateSignatures` verifies raw signatures first and takes at most 16 children, which it neither consumes nor closes.
- `AggregateSignaturesOnly` takes the claims the result proves too, in any order; each must be one the inputs cover.
- `Bytes()` is the proof alone: send the claims (`XmssClaims()`, `SphincsClaims()`) alongside it.
- `AggregateFromBytes` takes the claims in any order (a repeat counts once) and rejects any other set, so every `Aggregate` is proven.
- `Setup(threads)` fails if the prover already runs with another thread count. See [Proving](../../README.md#proving).
