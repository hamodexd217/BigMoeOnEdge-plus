#!/usr/bin/env python3
"""Print the header of a GGUF file: metadata keys with values, then every tensor (name, shape, type).

Reads only the header (a few MB), never the weights, so it is fast on a 12 GB file and needs nothing but Python 3.

    python3 gguf_header_dump.py model.gguf > model-header.txt

Send the output file when a model will not load (what the engine expects can then be compared with what the file has).
Long arrays are cut to their first values; use --full to print them completely.
"""
import struct
import sys

TYPES = {0: "u8", 1: "i8", 2: "u16", 3: "i16", 4: "u32", 5: "i32", 6: "f32", 7: "bool", 8: "str", 9: "arr", 10: "u64", 11: "i64", 12: "f64"}
FMT = {0: "<B", 1: "<b", 2: "<H", 3: "<h", 4: "<I", 5: "<i", 6: "<f", 7: "<?", 10: "<Q", 11: "<q", 12: "<d"}
GGML = {0: "F32", 1: "F16", 2: "Q4_0", 3: "Q4_1", 6: "Q5_0", 7: "Q5_1", 8: "Q8_0", 9: "Q8_1", 10: "Q2_K", 11: "Q3_K", 12: "Q4_K", 13: "Q5_K",
        14: "Q6_K", 15: "Q8_K", 16: "IQ2_XXS", 17: "IQ2_XS", 18: "IQ3_XXS", 19: "IQ1_S", 20: "IQ4_NL", 21: "IQ3_S", 22: "IQ2_S", 23: "IQ4_XS",
        24: "I8", 25: "I16", 26: "I32", 27: "I64", 28: "F64", 29: "IQ1_M", 30: "BF16", 34: "TQ1_0", 35: "TQ2_0", 39: "MXFP4", 40: "NVFP4"}


class Reader:
    def __init__(self, f):
        self.f = f

    def take(self, n):
        b = self.f.read(n)
        if len(b) != n:
            raise EOFError("truncated GGUF header")
        return b

    def num(self, t):
        fmt = FMT[t]
        return struct.unpack(fmt, self.take(struct.calcsize(fmt)))[0]

    def string(self):
        n = struct.unpack("<Q", self.take(8))[0]
        return self.take(n).decode("utf-8", "replace")

    def value(self, t, full):
        if t == 8:
            return self.string()
        if t == 9:
            et = struct.unpack("<I", self.take(4))[0]
            n = struct.unpack("<Q", self.take(8))[0]
            keep = n if full else min(n, 12)
            items = [self.value(et, full) for _ in range(keep)]
            for _ in range(n - keep):  # skip the rest without keeping it
                self.value(et, False)
            tail = "" if keep == n else f", ... ({n} items)"
            return "[" + ", ".join(str(i) for i in items) + tail + "]"
        return self.num(t)


def main(argv):
    full = "--full" in argv
    paths = [a for a in argv[1:] if not a.startswith("--")]
    if len(paths) != 1:
        print(__doc__)
        return 2
    with open(paths[0], "rb") as f:
        r = Reader(f)
        if r.take(4) != b"GGUF":
            print("not a GGUF file")
            return 1
        version = struct.unpack("<I", r.take(4))[0]
        n_tensors, n_kv = struct.unpack("<QQ", r.take(16))
        print(f"GGUF version {version}, {n_tensors} tensors, {n_kv} metadata keys")
        print("\n== metadata ==")
        for _ in range(n_kv):
            key = r.string()
            t = struct.unpack("<I", r.take(4))[0]
            v = r.value(t, full)
            shown = repr(v) if t == 8 and len(v) < 200 else (str(v)[:200] + "..." if len(str(v)) > 200 and not full else v)
            print(f"{key} [{TYPES.get(t, t)}] = {shown}")
        print("\n== tensors ==")
        for _ in range(n_tensors):
            name = r.string()
            nd = struct.unpack("<I", r.take(4))[0]
            dims = struct.unpack("<" + "Q" * nd, r.take(8 * nd))
            ty = struct.unpack("<I", r.take(4))[0]
            r.take(8)  # offset
            print(f"{name}  {list(dims)}  {GGML.get(ty, ty)}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
