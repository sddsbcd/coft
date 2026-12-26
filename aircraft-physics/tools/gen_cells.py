#!/usr/bin/env python3
"""Generate the P0 C172 cell/blocker surface JSON from simple geometry.

This is a deterministic geometry helper, not a CFD mesh generator. The numbers
are engineering estimates for the P0 Cessna 172P-like package; see
aircraft/c172/README.md for sources and limitations.
"""

from __future__ import annotations

import argparse
import json
import math
from pathlib import Path


def wing_cells(dihedral_deg: float = 5.0) -> list[dict]:
    cells = []
    half_span = 5.5
    strips_per_side = 14
    strip_width = (2.0 * half_span) / (2 * strips_per_side)
    area = 16.2 / (2 * strips_per_side)
    chord = area / strip_width
    incidence = 0.05
    ci, si = math.cos(incidence), math.sin(incidence)
    dihedral = math.radians(dihedral_deg)
    for side, sign in (("l", -1.0), ("r", 1.0)):
        # Rotate the flat wing triad (forward, normal, span) about the local
        # forward axis so each wingtip is raised.  n' = n*cos(d) + s*sin(d),
        # s' = s*cos(d) - n*sin(d), with d = -sign*dihedral.
        d = -sign * dihedral
        cd, sd = math.cos(d), math.sin(d)
        normal = (-si * cd, sd, -ci * cd)
        span = (si * sd, cd, ci * sd)
        for i in range(strips_per_side):
            y = sign * (i + 0.5) * strip_width
            cell = {
                "id": f"wing_{side}_{i + 1}",
                "group": "wing",
                "r": [-0.10, round(y, 6), -0.25],
                "area": round(area, 6),
                "chord": round(chord, 6),
                "span": round(strip_width, 6),
                "forward": [round(ci, 9), 0.0, round(-si, 9)],
                "normal": [round(normal[0], 9), round(normal[1], 9), round(normal[2], 9)],
                "spanAxis": [round(span[0], 9), round(span[1], 9), round(span[2], 9)],
                "thickness": round(chord * 0.12, 6),
                "tableId": "wing",
                "emitterGroup": "wing",
                "receiverGroup": "tail",
            }
            if i >= strips_per_side - 3:
                # Positive roll command: left aileron increases lift, right decreases.
                cell["controlBinding"] = {
                    "id": "aileron",
                    "sign": 1.0 if sign < 0 else -1.0,
                    "gain": 1.0,
                }
            cells.append(cell)
    return cells


def tail_cells() -> list[dict]:
    cells = []
    half_span = 1.75
    strips_per_side = 5
    strip_width = (2.0 * half_span) / (2 * strips_per_side)
    area = 2.0 / (2 * strips_per_side)
    chord = area / strip_width
    for side, sign in (("l", -1.0), ("r", 1.0)):
        for i in range(strips_per_side):
            y = sign * (i + 0.5) * strip_width
            cells.append(
                {
                    "id": f"htail_{side}_{i + 1}",
                    "group": "tail",
                    "r": [-4.90, round(y, 6), -0.10],
                    "area": round(area, 6),
                    "chord": round(chord, 6),
                    "span": round(strip_width, 6),
                    "forward": [1.0, 0.0, 0.0],
                    "normal": [0.0, 0.0, -1.0],
                    "spanAxis": [0.0, 1.0, 0.0],
                    "thickness": round(chord * 0.10, 6),
                    "tableId": "tail",
                    "emitterGroup": "tail",
                    "receiverGroup": "none",
                    # Positive pitch command = elevator trailing edge up = tail lift down.
                    "controlBinding": {"id": "elevator", "sign": -1.0, "gain": 1.0},
                }
            )
    return cells


def fin_cells() -> list[dict]:
    cells = []
    area = 0.275
    chord = 0.90
    strip_height = area / chord
    for i in range(4):
        z = -0.35 - (i + 0.5) * strip_height
        cells.append(
            {
                "id": f"fin_{i + 1}",
                "group": "fin",
                "r": [-4.40, 0.0, round(z, 6)],
                "area": round(area, 6),
                "chord": round(chord, 6),
                "span": round(strip_height, 6),
                "forward": [1.0, 0.0, 0.0],
                "normal": [0.0, 1.0, 0.0],
                "spanAxis": [0.0, 0.0, 1.0],
                "thickness": round(chord * 0.10, 6),
                "tableId": "fin",
                "emitterGroup": "fin",
                "receiverGroup": "none",
                # Positive yaw command = right yaw = tail force to the left.
                "controlBinding": {"id": "rudder", "sign": -1.0, "gain": 1.0},
            }
        )
    return cells


def surface(dihedral_deg: float = 5.0) -> dict:
    blockers = [
        {
            "id": "fuselage",
            "center": [0.0, 0.0, 0.0],
            "halfExtents": [3.60, 0.52, 0.60],
            "orientation": [1.0, 0.0, 0.0, 0.0],
            "k": 0.55,
            "L": 2.0,
            "cd": 0.45,
        }
    ]
    return {"cells": wing_cells(dihedral_deg) + tail_cells() + fin_cells(), "blockers": blockers}


def main() -> None:
    parser = argparse.ArgumentParser()
    default_out = (
        Path(__file__).resolve().parent.parent.parent / "aircraft" / "c172" / "aero_surface.json"
    )
    parser.add_argument("--out", type=Path, default=default_out)
    parser.add_argument("--dihedral-deg", type=float, default=5.0)
    args = parser.parse_args()
    args.out.parent.mkdir(parents=True, exist_ok=True)
    data = surface(args.dihedral_deg)
    args.out.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"wrote {args.out} ({len(data['cells'])} cells, {len(data['blockers'])} blockers, "
          f"dihedral={args.dihedral_deg} deg)")


if __name__ == "__main__":
    main()
