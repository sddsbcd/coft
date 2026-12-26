# Cessna 172P-like P0 aircraft package

This package is a **P0 engineering estimate**, not an official Cessna 172P
flight model. It is meant to exercise the COFT aircraft physics pipeline:
cell/blocker aerodynamics, static trim, the 60 Hz closed loop, and content
package loading.

## Data sources and assumptions

- Geometry uses approximate public Cessna 172P figures: wing area 16.2 m²,
  span 11.0 m, and a conventional tail/fin layout. The wing is split into
  28 spanwise cells, the horizontal tail into 10 cells, and the fin into 4
  cells (42 cells total). Each wing panel carries about 5° of upper
  dihedral (the cell normal and span axes are rotated about the local
  forward axis). This is a P0 stability estimate for sideslip-roll
  coupling, not surveyed rigging geometry; it removed the slow lateral
  divergence seen in the five-minute trim drift test.
- Mass is 1043 kg (about 2300 lb, a typical loaded weight), and the inertia
  values (1288 / 1825 / 2668 kg·m²) are engineering estimates in the
  expected C172P range. They are not measured for a specific airframe.
- The engine is represented by a constant 2400 N maximum thrust source at
  100% throttle; this is a P0 stand-in for a 160 hp piston engine and
  fixed-pitch propeller. Propeller efficiency, mixture, density lapse, and
  propwash are not modeled.
- Lift/drag/moment tables are smooth hand-built estimates (symmetric tail
  and fin, cambered main wing) intended for trim and stability smoke tests.
  They are not wind-tunnel data and do not model flap settings or a
  detailed stall.
- One fuselage blocker represents gross drag and tail shadowing. Gear,
  flaps, ground handling, damage, and systems are outside P0.

Public references consulted for the rough figures include the Cessna 172P
specifications and the community JSBSim `c172p` model as a structural
reference. No JSBSim code or XML files are copied into this package; any
future import of third-party data must keep its license and attribution
separate. There is no official POH data file bundled here.

## Controls

- `elevator` on all horizontal-tail cells (`PITCH`; positive command is
  trailing-edge-up and produces a nose-up pitch moment in this P0 model).
- `aileron` on the outer three wing strips per side (`ROLL`; positive command
  rolls right by increasing left-wing lift and reducing right-wing lift).
- `rudder` on all four fin cells (`YAW`; positive command yaws right).

Flap and gear commands are accepted by `PilotCommand` but are not connected
to surfaces in P0.

## Regeneration and limitations

`tools/gen_cells.py` in the aircraft-physics repository regenerates
`aero_surface.json` deterministically. The per-cell force and moment
coefficients remain the source of truth. Expect tests and parameter
calibration to refine these numbers; do not use this package for flight
training, control-law design, or certification.
