from hashlib import sha256
import json
from pathlib import Path
import struct
import sys
from zipfile import ZipFile


def read_prefixed(data, offset=0):
    size, = struct.unpack_from("<I", data, offset)
    start = offset + 4
    stop = start + size
    if stop > len(data):
        raise ValueError("APK signing field is truncated")
    return data[start:stop], stop


def apk_certificate(path):
    with ZipFile(path) as archive:
        central_offset = archive.start_dir

    with path.open("rb") as stream:
        stream.seek(central_offset - 24)
        size, magic = struct.unpack("<Q16s", stream.read(24))
        if magic != b"APK Sig Block 42":
            raise ValueError("APK signing block is missing")
        stream.seek(central_offset - size - 8)
        block = stream.read(size + 8)

    if struct.unpack_from("<Q", block)[0] != size:
        raise ValueError("APK signing block size fields disagree")
    offset = 8
    while offset < len(block) - 24:
        pair_size, scheme = struct.unpack_from("<QI", block, offset)
        next_offset = offset + 8 + pair_size
        if next_offset > len(block) - 24 or pair_size < 4:
            raise ValueError("APK signing pair is malformed")
        if scheme in (0x7109871A, 0xF05368C0):
            signers, _ = read_prefixed(block[offset + 12:next_offset])
            signer, _ = read_prefixed(signers)
            signed_data, _ = read_prefixed(signer)
            _, certificate_offset = read_prefixed(signed_data)
            certificates, _ = read_prefixed(signed_data, certificate_offset)
            certificate, _ = read_prefixed(certificates)
            return sha256(certificate).hexdigest()
        offset = next_offset

    raise ValueError("No supported signing scheme found")


def verify(apk, expected_catalog, old_apk):
    with ZipFile(apk) as package:
        if package.testzip() is not None:
            raise ValueError("APK failed ZIP integrity validation")
        if "lib/arm64-v8a/libopencv_java4.so" not in package.namelist():
            raise ValueError("APK is missing its ARM64 native dependency")
        local_catalog = json.loads(package.read("assets/elixir_costs.json"))
        if local_catalog != json.loads(expected_catalog.read_text()):
            raise ValueError("APK card catalog differs from the target revision")
        if not any(
            b"Lcom/example/clashtracker/DeploymentMarker;" in package.read(name)
            for name in package.namelist()
            if name.startswith("classes") and name.endswith(".dex")
        ):
            raise ValueError("APK is missing the updated deployment detector")
    return {
        "file": apk.name,
        "apk_sha256": sha256(apk.read_bytes()).hexdigest(),
        "cards": len(local_catalog["cards"]),
        "same_certificate_as_previous": apk_certificate(apk) == apk_certificate(old_apk),
    }


if __name__ == "__main__":
    apk, expected_catalog, old_apk = map(Path, sys.argv[1:])
    print(json.dumps(verify(apk, expected_catalog, old_apk), ensure_ascii=False))
