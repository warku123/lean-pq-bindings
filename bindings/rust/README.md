# lean-pq

Safe Rust bindings for [leanVM](https://github.com/leanEthereum/leanVM)'s post-quantum signatures
and their aggregation.

- **leanXMSS** is synchronized: a key signs at `2^32` leaf indices, one message per leaf index.
- **leanSPHINCS** is stateless: a key signs at most `2^30` messages, with no state kept between them.
- **Aggregation** proves many signatures of both schemes in one recursive leanVM proof.
- **VRF** builds the leanVM consensus VRF tree over a key's slots.

Public keys and messages are 32 bytes in both schemes.

## Install

The crate is not on crates.io: it depends on leanVM by git revision.

<!-- x-release-please-start-version -->
```toml
[dependencies]
lean-pq = { git = "https://github.com/ethereum/lean-pq-bindings.git", tag = "v0.11.1" }
```
<!-- x-release-please-end -->

Build in release mode: debug builds of leanVM prove far slower.

Aggregation is the default `aggregation` feature, which pulls in leanVM's prover and verifier. To
only sign, verify and build VRF trees, add `default-features = false` to the dependency: the crate
then builds from leanVM's `lean_xmss`, `lean_sphincs` and `lean_vrf` crates alone, and `aggregate`,
`aggregate_only`, `setup`, `set_low_memory`, `Aggregate`, `MAX_CHILDREN` and `PROTOCOL_VERSION`
are not compiled.

## Sign and verify

```rust
use lean_pq::{sphincs, xmss};

let message = [0x42; 32];

let xmss_key = xmss::SecretKey::pruned([0x01; 32], 0..=1023)?; // a testnet key: from_seed(seed) is the specification's
let signature = xmss_key.sign(&message, 7)?;
xmss_key.public_key().verify(&message, &signature)?;

let sphincs_key = sphincs::SecretKey::from_seed([0x02; 32]);
let signature = sphincs_key.sign(&message);
sphincs_key.public_key().verify(&message, &signature)?;
# Ok::<(), lean_pq::Error>(())
```

A leanXMSS key keeps no record of the leaf indices it used. Persist a durable high-water leaf index
next to the key's bytes, and advance it before publishing a signature. Secret key bytes are secret
material: in both schemes they are the key's 32-byte seed.

- Building a leanXMSS key (`generate`, `from_seed`, `from_bytes`) hashes all `2^32` one-time keys,
  which takes hours on one core: build it once and keep its cache (below). The build runs on one
  thread and can be neither interrupted nor resumed; building the cache in parts, on several
  threads and with checkpoints, is a coming addition.
- `xmss::SecretKey::pruned(seed, first..=last)` builds a key over those leaf indices only, for
  testnets and custom setups as in the example: its public key is not the specification's, so keep
  the range with the seed. An empty range and a leaf index outside the range are errors.
- `to_bytes()` is the key's 32-byte seed, so `from_bytes` rebuilds the specification's key. Restore
  a pruned leanXMSS key with `xmss::SecretKey::pruned` and its range, or from its cache.
- `xmss::SecretKey::cache_to_bytes()` returns the key's cache, which is not secret: its range and
  the lowest level of its tree the key stores (64 MiB for the specification's key).
  `xmss::SecretKey::from_cache_bytes(seed, &public_key, &cache)` loads the key, pruned or not, from
  it instead of building the tree again, checking it against the public key.

## VRF

```rust
use lean_pq::vrf;

let key = vrf::Key::pruned([0x03; 32], 1000..2000)?; // a testnet range: Key::new(seed) is the whole tree
let root = key.root();
vrf::verify(&root, 1500, &key.proof(1500)?)?;
# Ok::<(), lean_pq::Error>(())
```

A key is a 32-byte seed. `Key::new(seed)` builds the `pq` specification's key, whose root,
`compute_vrf_root(seed)`, depends on the seed alone; it hashes all `2^31` slots, which is slow, so
keep its cache (below). `Key::pruned(seed, start..end)` builds a key over the slots `[start, end)`
only, for testnets as in the example: its root is not the specification's, so keep the range with
the seed. A proof is 1024 bytes: the slot's secret, then its leaf's 31 siblings, which reveal no
other secret. An empty range, a range past `2^31` and a slot outside the range are errors.

`Key::cache_to_bytes()` encodes the key's cache, its range and cached layer (no secret), and
`Key::from_cache_bytes(seed, &root, &cache)` rebuilds the key from its seed and that cache without
hashing the range, failing if the cache does not lead to `root`.

## Aggregate

```rust,no_run
use lean_pq::{aggregate, sphincs, xmss, Aggregate};

let message = [0x42; 32];
let xmss_key = xmss::SecretKey::pruned([0x01; 32], 0..=1023)?;
let sphincs_key = sphincs::SecretKey::from_seed([0x02; 32]);

let leaf = aggregate(
    &[],
    &[(xmss_key.public_key(), message, xmss_key.sign(&message, 7)?)],
    &[(sphincs_key.public_key(), message, sphincs_key.sign(&message))],
)?;
let root = aggregate(&[&leaf], &[], &[])?;

// The bytes are the proof alone: the receiver supplies the claims it expects.
let received = Aggregate::from_bytes(
    &root.to_bytes(),
    &[(xmss_key.public_key(), message)],
    &[(sphincs_key.public_key(), message)],
)?;
assert_eq!(received.xmss_claims(), root.xmss_claims());
# Ok::<(), lean_pq::Error>(())
```

- Aggregation verifies every raw signature before proving, and runs one proof at a time per process.
- `aggregate` takes at most `MAX_CHILDREN` (16) children; the result proves the union of their
  claims. `aggregate_only` takes the claims the result proves too, in any order; each must be one
  the inputs cover.
- An encoded aggregate is the proof alone, as leanVM encodes it. Send the claims alongside it, or
  let the receiver rebuild them, as Ethereum does from its validator bitfields.
- `Aggregate::from_bytes` verifies the proof against exactly the claims you pass, in any order;
  any other set of claims fails. Every aggregate value is proven.
- The first proof starts leanVM's prover pool and builds the aggregation guest; call `setup(threads)`
  to pay that earlier. See [Proving](../../README.md#proving).

## Build and test

From the repository root:

```sh
cargo test --release -p lean-pq
```

## License

MIT OR Apache-2.0
