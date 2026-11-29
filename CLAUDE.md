The goal is to implement FOSS app for https://www.thecrag.com, that uses the same API as the web UI.
Stage 1: no auth, online guide - navidate crags, list routes, see topos, show locations on map.
Stage 2: auth, logbook, ticking ascents.
Stage 3: offline storage of favourite crags, with topos.

# Screenshots

Almost every change here is visible, so before opening a PR refresh the screenshots:
- `just screenshots` (inside `nix-shell`) re-renders `docs/screenshots/*.png`, the README's
  images, from the real screens on prepared data. No device is needed; it runs in the test JVM
  (`app/src/test/.../screenshots/`: `ScreenshotApp` prepares the data, `ScreenshotTest` takes the shots).
- Commit the images that changed with the PR, and look at each of them first: the reviewer reads
  the change off the image diff.
- A change the existing shots do not show (a new screen, dialog or state) gets a shot of its own:
  add it to `ScreenshotTest`, and to the README when it is worth showing there.
  A dialog needs the by-hand capture `ScreenshotTest.routeFacts` uses.
- `map.png` cannot be rendered this way (MapLibre needs a device). It was captured from an Android
  emulator (API 34, `-gpu lavapipe`; with `swiftshader_indirect` the label outlines come out
  yellow), with the screenshot data copied into the debug app through `run-as` and the status bar
  cropped off. That takes several GB of disk and most of this VM's memory, so redo it only when a
  change touches the map screen; otherwise say in the PR that the map shot is stale.
