# Internal native bridge

`lean-pq-native` is a private Rust bridge for managed-language bindings in this repository.
It produces a `cdylib` that Java loads through JNA and a `staticlib` for Go cgo, Zig and Nim, and
owns the opaque Rust handles and buffers behind the `lpq_*` ABI declared in
[`include/lean_pq_native.h`](include/lean_pq_native.h).

It is consumed by the Java (JDK 8 and later), Go cgo, Zig and Nim bindings. This crate and header are internal: they are
not a supported or versioned general-purpose C API. `scripts/stage-static.sh` uses
`cargo zigbuild` to build and stage one explicit Rust target's static archive for Go, Zig and Nim
builds and release packaging.

Except on Windows, the library allocates with jemalloc and keeps freed pages, and its x86_64 and
Linux aarch64 builds hold the prover once per CPU tier, picked at run time: the build scripts set
`RUSTC_WRAPPER` to `scripts/tier-rustc` to compile them. See
[Proving](../../README.md#proving).

The bridge's byte encodings are likewise private: raw-signature inputs to `lpq_aggregate_create` are
concatenated fixed-width `public key (32) | message (32) | signature` records (1620 bytes for
leanXMSS, 7804 for leanSPHINCS), and claims, both those `lpq_aggregate_from_bytes` checks a proof
against and those the claim getters return, are concatenated 64-byte `public key | message`
records. Language wrappers use them only to talk to the bridge; they are not public serialization
formats. The one public encoding is an aggregate's: `lpq_aggregate_to_bytes` returns leanVM's own
proof encoding, which carries no claims.
