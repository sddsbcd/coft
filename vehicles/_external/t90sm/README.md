# T-90SM external track scan artifact

`track.json` is generated offline by `tools/scan_track.py` from `web-debug/models/T-90SM/scene.gltf`.
It stores the cold track-deformation parameters (bbox, side centers, lower-strip cut, suspension points)
in `vehicleRoot` local coordinates. The viewer reads it directly; it does not re-scan the track at runtime.

Source model: T-90SM by Muhamad Mirza Arrafi, CC-BY-4.0.
This directory is for local debugging; external assets are not part of the release package.
