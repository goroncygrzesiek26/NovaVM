#!/usr/bin/env python3
"""
Resolves and packages the exact ARM64 shared library closure (DT_NEEDED) and
essential QEMU BIOS/ROM files from the official Termux aarch64 repository into
a single zip asset (app/src/main/assets/qemu-runtime-libs.zip).
"""

import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.request
import zipfile
from collections import deque

REPOS = [
    ("https://packages.termux.dev/apt/termux-main", "dists/stable/main/binary-aarch64/Packages"),
    ("https://packages.termux.dev/apt/termux-x11", "dists/x11/main/binary-aarch64/Packages"),
]

ROOT_PACKAGES = [
    "qemu-system-aarch64",
    "qemu-system-x86-64",
    "qemu-utils",
    "qemu-common",
]

# Standard Android Bionic system libraries always present on device.
ANDROID_SYSTEM_LIBS = {
    "libc.so",
    "libm.so",
    "libdl.so",
    "liblog.so",
    "libandroid.so",
    "libOpenSLES.so",
    "libaaudio.so",
    "libmediandk.so",
    "libz.so",
    "libstdc++.so",
}

KEEP_SHARE_PREFIXES = (
    "bios",
    "vgabios",
    "efi-virtio",
    "efi-e1000",
    "kvmvapic",
    "linuxboot",
    "multiboot",
    "pvh.bin",
    "pxe-virtio",
    "qboot.rom",
    "keymaps/",
)


def download(url: str, dest: str) -> None:
    req = urllib.request.Request(url, headers={"User-Agent": "curl/8.5.0"})
    with urllib.request.urlopen(req, timeout=60) as resp, open(dest, "wb") as out:
        shutil.copyfileobj(resp, out)


def parse_packages(text: str) -> dict[str, dict[str, str]]:
    pkgs: dict[str, dict[str, str]] = {}
    cur: dict[str, str] = {}
    for line in text.splitlines():
        if not line.strip():
            if "Package" in cur:
                pkgs[cur["Package"]] = cur
            cur = {}
            continue
        if ":" in line and not line[0].isspace():
            k, v = line.split(":", 1)
            cur[k.strip()] = v.strip()
    if "Package" in cur:
        pkgs[cur["Package"]] = cur
    return pkgs


def parse_depends(dep_str: str) -> list[str]:
    result = []
    for part in dep_str.split(","):
        alt = part.split("|")[0].strip()
        name = re.split(r"[\s(]", alt)[0].strip()
        if name:
            result.append(name)
    return result


def get_needed_libs(elf_path: str) -> list[str]:
    try:
        out = subprocess.check_output(
            ["readelf", "-d", elf_path],
            stderr=subprocess.DEVNULL,
            text=True,
        )
    except Exception:
        return []
    return re.findall(r"\(NEEDED\)\s+Shared library:\s+\[([^\]]+)\]", out)


def main() -> int:
    if len(sys.argv) != 2:
        print(f"Usage: {sys.argv[0]} <output.zip>", file=sys.stderr)
        return 2

    out_zip = os.path.abspath(sys.argv[1])
    os.makedirs(os.path.dirname(out_zip), exist_ok=True)

    with tempfile.TemporaryDirectory(prefix="novavm-qemu-libs-") as tmp:
        pkgs: dict[str, dict[str, str]] = {}
        for idx, (repo_base, rel_index) in enumerate(REPOS):
            pkg_index_path = os.path.join(tmp, f"Packages_{idx}")
            print(f"Downloading Termux Packages index from {repo_base}...")
            download(f"{repo_base}/{rel_index}", pkg_index_path)
            with open(pkg_index_path, "r", encoding="utf-8", errors="replace") as f:
                parsed = parse_packages(f.read())
            for k, v in parsed.items():
                v["_repo_base"] = repo_base
                pkgs[k] = v
        print(f"Parsed {len(pkgs)} packages across Termux main + x11 indexes.")

        # Resolve transitive package dependency graph.
        needed_pkgs: list[str] = []
        seen: set[str] = set()
        queue = deque(ROOT_PACKAGES)
        while queue:
            name = queue.popleft()
            if name in seen or name not in pkgs:
                continue
            seen.add(name)
            needed_pkgs.append(name)
            for dep in parse_depends(pkgs[name].get("Depends", "")):
                if dep not in seen:
                    queue.append(dep)

        print(f"Resolved {len(needed_pkgs)} Termux packages for QEMU closure.")

        root_fs = os.path.join(tmp, "rootfs")
        os.makedirs(root_fs, exist_ok=True)
        debs_dir = os.path.join(tmp, "debs")
        os.makedirs(debs_dir, exist_ok=True)

        for name in needed_pkgs:
            rel_url = pkgs[name].get("Filename", "")
            if not rel_url:
                continue
            deb_path = os.path.join(debs_dir, f"{name}.deb")
            download(f"{pkgs[name]['_repo_base']}/{rel_url}", deb_path)
            subprocess.check_call(["dpkg-deb", "-x", deb_path, root_fs])

        usr_dir = os.path.join(root_fs, "data", "data", "com.termux", "files", "usr")
        bin_dir = os.path.join(usr_dir, "bin")
        lib_dir = os.path.join(usr_dir, "lib")
        share_qemu = os.path.join(usr_dir, "share", "qemu")

        # Trace exact DT_NEEDED closure starting from the 3 QEMU executables.
        seed_bins = [
            os.path.join(bin_dir, "qemu-system-aarch64"),
            os.path.join(bin_dir, "qemu-system-x86_64"),
            os.path.join(bin_dir, "qemu-img"),
        ]
        lib_queue: deque[str] = deque()
        for b in seed_bins:
            if os.path.isfile(b):
                for lib in get_needed_libs(b):
                    lib_queue.append(lib)

        resolved_libs: dict[str, str] = {}
        missing_libs: set[str] = set()

        while lib_queue:
            soname = lib_queue.popleft()
            if soname in resolved_libs or soname in ANDROID_SYSTEM_LIBS:
                continue
            candidate = os.path.join(lib_dir, soname)
            if not os.path.exists(candidate):
                missing_libs.add(soname)
                continue
            real_path = os.path.realpath(candidate)
            if not os.path.isfile(real_path):
                missing_libs.add(soname)
                continue
            resolved_libs[soname] = real_path
            for sub in get_needed_libs(real_path):
                if sub not in resolved_libs and sub not in ANDROID_SYSTEM_LIBS:
                    lib_queue.append(sub)

        print(f"Resolved {len(resolved_libs)} shared libraries (missing: {sorted(missing_libs)})")
        if missing_libs:
            print(f"WARNING: missing libs: {sorted(missing_libs)}", file=sys.stderr)

        with zipfile.ZipFile(out_zip, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
            for soname, real_path in sorted(resolved_libs.items()):
                zf.write(real_path, arcname=f"lib/{soname}")

            share_count = 0
            if os.path.isdir(share_qemu):
                for dirpath, _, filenames in os.walk(share_qemu):
                    for fn in sorted(filenames):
                        full = os.path.join(dirpath, fn)
                        rel = os.path.relpath(full, share_qemu).replace("\\", "/")
                        if any(rel.startswith(p) for p in KEEP_SHARE_PREFIXES):
                            if os.path.isfile(os.path.realpath(full)):
                                zf.write(os.path.realpath(full), arcname=f"share/qemu/{rel}")
                                share_count += 1

        size_mb = os.path.getsize(out_zip) / (1024 * 1024)
        print(f"Wrote {out_zip}: {len(resolved_libs)} libs + {share_count} BIOS/ROM files ({size_mb:.2f} MB)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
