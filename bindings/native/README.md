# Internal native bridge

`lean-pq-native` is a private Rust bridge for managed-language bindings in this repository.
It produces a `cdylib` that Java loads through FFM and a `staticlib` for Go cgo, Zig and Nim, and
owns the opaque Rust handles and buffers behind the `lpq_*` ABI declared in
[`include/lean_pq_native.h`](include/lean_pq_native.h).

It is consumed by the Java (JDK 25, FFM), Go cgo, Zig and Nim bindings. This crate and header are internal: they are
not a supported or versioned general-purpose C API. `scripts/stage-static.sh` uses
`cargo zigbuild` to build and stage one explicit Rust target's static archive for Go, Zig and Nim
builds and release packaging.

Except on Windows, the library allocates with jemalloc, which returns memory to the kernel 12
seconds after the last aggregation, and its x86_64 and Linux aarch64 builds hold the prover once per
CPU tier, picked at run time: the build scripts set
`RUSTC_WRAPPER` to `scripts/tier-rustc` to compile them. See
[Proving](../../README.md#proving).

The bridge's byte encodings are likewise private: raw-signature inputs to `lpq_aggregate_create` are
concatenated fixed-width `public key (40) | message (40) | signature` records (2344 bytes for
leanXMSS, 6852 for leanSPHINCS), and claims, both those `lpq_aggregate_from_bytes` checks a proof
against and those the claim getters return, are concatenated 80-byte `public key | message`
records. Language wrappers use them only to talk to the bridge; they are not public serialization
formats. The one public encoding is an aggregate's: `lpq_aggregate_to_bytes` returns leanVM's own
proof encoding, which carries no claims.

On Linux `x86_64` and `aarch64`, `lpq_sphincs_verify` and `lpq_xmss_verify` run the proved
leanSPHINCS and leanXMSS machine code, which [`../proved_sphincs`](../proved_sphincs) links from
the leanVM checkout. Building there needs `clang` and `llvm-objcopy` from LLVM 19 or later, which
Rust's `llvm-tools` component holds. On Linux, `build.rs` links the `cdylib` with
`-Wl,--no-relax`, which keeps those instructions as they are; a program that links the `staticlib`
must pass the flag itself (see
[Verified signatures on Linux](../../README.md#verified-signatures-on-linux)).
`LEAN_PQ_LINK_RELAX=allow` leaves the flag out, for a linker that rejects it, such as Zig's
(`cargo zigbuild`).