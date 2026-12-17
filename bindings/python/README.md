# py-lean-pq

Python bindings for leanVM's post-quantum signatures, built on the safe Rust
facade `lean-pq`:

- **leanXMSS**: stateful hash-based signatures, `2^32` leaf indices per key.
- **leanSPHINCS**: stateless hash-based signatures.
- **VRF**: the consensus VRF tree.
- **Aggregation**: a recursive proof that every listed public key signed its
  message. Aggregates can be combined into larger aggregates.

Public keys and messages are 32 bytes. Signatures are plain fixed-length
`bytes` (1556 for leanXMSS, 7740 for leanSPHINCS). Errors raise
`LeanPqError`; a seed, message, public key, or signature of the wrong length
raises `ValueError`. Key generation, signing, verification, aggregation, and
aggregate decoding release the GIL.

Requires Python >= 3.11. Wheels are built for Linux (x86_64, aarch64; glibc +
musl), macOS arm64, and Windows x86_64. The Windows wheels link the C runtime
statically, so they need no Visual C++ redistributable. x86_64 wheels require
a CPU with AVX2 and PCLMULQDQ.

## Install

<!-- x-release-please-start-version -->
```bash
pip install py-lean-pq==0.11.1
```
<!-- x-release-please-end -->

The same library is published for Node.js (`@kevaundray/lean-pq` on npm), Java
(`io.github.crate-crypto:lean-pq` on Maven Central), Go (`go get`), and Zig (a
`zig fetch` package on each GitHub release); see the
[repository README](https://github.com/ethereum/lean-pq-bindings#install).

## Sign and verify

```python
import py_lean_pq as lpq

message = b"\x42" * 32

## Aggregate

```python
leaf = lpq.aggregate(
    xmss=[(xmss_key.public_key, message, xmss_sig)],
    sphincs=[(sphincs_key.public_key, message, sphincs_sig)],
)
root = lpq.aggregate(children=[leaf])
proof = root.to_bytes()

received = lpq.Aggregate.from_bytes(proof, root.xmss_claims, root.sphincs_claims)
```

- `aggregate(children=(), xmss=(), sphincs=())` verifies raw signatures before proving and takes at most 16 children. The result proves the union of their claims, or with `xmss_claims` or `sphincs_claims` exactly those claims, in any order, each one the inputs cover; an omitted list means none.
- `to_bytes()` is the proof alone: send the claims alongside it, or let the receiver rebuild them.
- `Aggregate.from_bytes(data, xmss_claims=(), sphincs_claims=())` accepts exactly those `(public_key, message)` claims, in any order, and raises `LeanPqError` otherwise. `xmss_claims` and `sphincs_claims` are sorted lists.
- `setup` raises `LeanPqError` if the prover already runs with another thread count. See [Proving](../../README.md#proving).
- A process forked after the prover started cannot aggregate: give `multiprocessing` the `spawn` or `forkserver` start method.

## VRF

```python
key = lpq.VrfKey.from_seed_pruned(b"\x03" * 32, 1000, 2000)  # a testnet range: from_seed(seed) is the whole tree
root = key.root()  # 32 bytes, the validator's VRF root

proof = key.proof(1500)  # 1024 bytes: the secret, then its leaf's 31 siblings
lpq.vrf_verify(root, 1500, proof)  # raises LeanPqError if invalid
```

A key is a 32-byte seed. `VrfKey.from_seed(seed)` builds the `pq` specification's key, whose root, `compute_vrf_root(seed)`, depends on the seed alone; it hashes all `2^31` slots, which is slow, so keep its cache (below). `VrfKey.from_seed_pruned(seed, start, end)` builds a key over the slots `[start, end)` only, for testnets as in the example: its root is not the specification's, so keep the range with the seed. A proof costs about `3 sqrt(R)` hashes for `R` slots. A proof is 1024 bytes: the slot's secret, then its leaf's 31 siblings, which reveal no other secret. Range endpoints and slots passed to `proof` must fit an unsigned 32-bit integer; other integer values raise `OverflowError`. Within that domain, an empty range, a range past `2^31` and a slot outside the range raise `LeanPqError`.

`cache_to_bytes()` encodes the key's cache, its range and cached layer (about `32 sqrt(R)` bytes, no secret), and `VrfKey.from_cache_bytes(seed, root, cache)` rebuilds the key from its seed and that cache without hashing the range. It raises `ValueError` if the cache is malformed or does not lead to `root`.

## Development

```bash
uv run --extra dev maturin develop --release
uv run --extra dev pytest tests/ -v
uv run --extra dev python -m mypy.stubtest py_lean_pq --allowlist stubtest_allowlist.txt
```

Always build in release: debug builds of leanVM prove roughly 30x slower.

## License

MIT OR Apache-2.0
