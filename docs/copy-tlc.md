# Copy a new version of TLC

`.config/code-slop/mise.toml` pins TLC from a release of this repository, because the TLA+ project replaces the jar of
its release v1.8.0 at each commit to master, and the new jar does not match the checksum of the pin. A new version of
TLC therefore needs a new copy before the pin changes:

1. Download the jar into a new folder, print its checksum, and read the commit of TLA+ from the first line that TLC
   prints, such as `8650790` in `(rev: 8650790)`:

   ```shell
   gh release download v<version> --repo tlaplus/tlaplus --pattern tla2tools.jar
   shasum -a 256 tla2tools.jar
   java -cp tla2tools.jar tlc2.TLC
   ```

2. Check the models with the jar. This command has to exit with 0:

   ```shell
   TLA2TOOLS=<path of the jar> scripts/check-models.sh
   ```

3. Ask the maintainer, and create the release of the copy. Its notes name the release and the commit of TLA+ and the
   checksum of the jar:

   ```shell
   gh release create tla2tools-<version>-<commit> tla2tools.jar --latest=false --notes-file <file>
   ```

4. In the pin of `http:tla2tools` in `.config/code-slop/mise.toml`, set the version `<version>-<commit>` and the
   checksum, and run `mise -C .config/code-slop install`.

Never delete the release of an earlier copy, because `mise install` in an earlier commit downloads the jar from it.
