# Phase 4E — Safe Cubism Package Archive Import

## Scope

This phase adds a renderer-independent ZIP import boundary for user-provided
Live2D/Cubism packages. It extracts archives into a caller-provided app-private
package directory and publishes the package only after extraction succeeds.

The importer:

- streams archive contents instead of trusting ZIP-reported sizes;
- limits entry count, individual uncompressed file size, and total uncompressed size;
- rejects absolute paths, Windows drive paths, backslashes, NUL bytes, and
  traversal segments;
- checks canonical destinations remain inside a fresh staging directory;
- rejects duplicate destination files and package IDs that already exist;
- requires exactly one `.model3.json` candidate before committing the package;
- extracts into a staging directory and renames it into place only after success;
- removes incomplete staging data on failure.

## Security and integration contract

- The destination must be an app-private directory owned by Lumi. Do not pass
  shared storage or a user-selected arbitrary directory.
- The caller owns the app's Storage Access Framework picker and supplies its
  opened `InputStream`; the importer closes that stream.
- The package ID is an internal identifier, not a user-controlled path.
- The importer is not a JSON parser, Cubism validator, or renderer. Finding one
  manifest filename does not validate its contents or referenced assets.
- A subsequent manifest adapter must parse the actual JSON, resolve every
  referenced file relative to the manifest directory, reject unsupported
  references, and pass only package-relative paths to
  `LumiAvatarModelPackageValidator`.
- The Android file-access adapter must canonicalize every resolved file and
  enforce package-root confinement, including symlinks, before reading it.
- Only after package validation and a successful Cubism SDK load may the app
  set `modelAvailable=true` or transition the runtime to `READY`.
- No Cubism SDK/Core binaries, proprietary model files, or generated model
  assets are included.

## Validation

JVM unit tests cover successful extraction, traversal and absolute-path
rejection, Windows paths, entry and byte limits, missing/ambiguous manifests,
unsafe/reused package IDs, and staging cleanup.

The repository CI remains the authoritative Android/Gradle build check.
