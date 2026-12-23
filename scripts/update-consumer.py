"""Updates a repository that uses code-slop to the jars in a release directory and installs the new copies.

    python3 scripts/update-consumer.py <repository> <release directory> [--no-install]

The release directory holds <version>/code-slop-<name>-<version>.jar, as `gradle copyReleaseJars` writes it to
build/release or as the assets of a GitHub release are downloaded into it. For the version that mise.toml of the
repository pins, the script sets the checksums of the jars in mise.toml and gradle/verification-metadata.xml. It then
runs `code-slop install-vendored-copy` from that jar in the repository. docs/release.md, "Update a consumer",
describes the update.
"""
import hashlib
import pathlib
import re
import subprocess
import sys

NAMES = ("code-slop-cli", "code-slop-detekt")
ENTRY = r"""^\s*["']http:code-slop-cli["']\s*=\s*\{"""
PIN = re.compile(ENTRY + r"""[^\n]*?\bversion\s*=\s*["']([^"']+)["']""", re.M)


def main(repository: pathlib.Path, release: pathlib.Path, install: bool) -> None:
    mise = repository / "mise.toml"
    pin = PIN.search(mise.read_text())
    if pin is None:
        sys.exit("mise.toml pins no version of http:code-slop-cli")
    version = pin.group(1)
    sums = {}
    for name in NAMES:
        jar = release / version / f"{name}-{version}.jar"
        if jar.is_file():
            sums[name] = hashlib.sha256(jar.read_bytes()).hexdigest()
            print(f"{name} {version} sha256:{sums[name]}")
    text, count = re.subn(
        "(" + ENTRY + r"""[^\n]*\bchecksum\s*=\s*["']sha256:)[0-9a-f]{64}(["'])""",
        lambda m: m.group(1) + sums["code-slop-cli"] + m.group(2),
        mise.read_text(),
        flags=re.M,
    )
    assert count == 1, "mise.toml pins no checksum of http:code-slop-cli"
    mise.write_text(text)
    metadata = repository / "gradle/verification-metadata.xml"
    if metadata.is_file():
        text = metadata.read_text()
        for name, digest in sums.items():
            pattern = (
                r'(<component group="de\.seuhd\.codeslop" name="' + name + r'" version="' + re.escape(version)
                + r'">\s*<artifact name="[^"]+">\s*<sha256 value=")[0-9a-f]{64}'
            )
            text = re.sub(pattern, lambda m: m.group(1) + digest, text)
        metadata.write_text(text)
    if install:
        jar = release / version / f"code-slop-cli-{version}.jar"
        subprocess.run(["java", "-jar", str(jar), "install-vendored-copy", "--root", str(repository)], check=True)


if __name__ == "__main__":
    arguments = [a for a in sys.argv[1:] if not a.startswith("--")]
    if len(arguments) != 2:
        sys.exit(__doc__)
    main(pathlib.Path(arguments[0]), pathlib.Path(arguments[1]), "--no-install" not in sys.argv)
