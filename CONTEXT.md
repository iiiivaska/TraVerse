# TraVerse

Cycling exploration domain covering Fog of War map discovery, hexagonal territories, privacy zones, exploration quests, offline region packs, route planning, ride recording, bike maintenance, external activity imports, and future social exploration.

## Exploration & Map

**Fog of War**:
The opaque overlay concealing unexplored areas of the world map until revealed by a Rider's qualifying Rides.
_Avoid_: Cloud, veil, dark layer, mask

**Hex**:
A single hexagonal cell in the global spatial grid used to measure exploration progress, award Achievements, and compare coverage across Riders.
_Avoid_: Tile, square, cell, polygon, cluster

**Territory**:
The aggregate set of map area and Hexes revealed by a Rider (or shared across a Group Ride).
_Avoid_: Footprint, heatmap, coverage map

**Privacy Zone**:
A Rider-defined geographic area (such as home or work) whose revealed Hexes and Track endpoints are masked when sharing, exporting, or comparing Territory with others.
_Avoid_: Safe zone, home radius, blur zone, hidden area

**Quest**:
An exploration objective generated for or chosen by a Rider—combining target unexplored Hexes or a thematic local exploration goal with a suggested Route and completion state.
_Avoid_: Mission, challenge, task, errand

**Achievement**:
A long-term milestone or badge earned by unlocking Hex counts, completing geographic areas, or reaching exploration milestones across Rides.
_Avoid_: Trophy, medal, quest

**Region Pack**:
A single downloadable geographic bundle combining offline vector map data, a cycling routing graph, and the rideable Hex index for a region.
_Avoid_: Offline map, tile pack, graph download, map bundle

## Riding & Navigation

**Ride**:
A completed or in-progress cycling session belonging to a Rider, optionally linked to a Bike, a Quest, and an Activity Import source.
_Avoid_: Workout, session, activity, trip

**Track**:
The recorded sequence of timestamped GPS points captured during a Ride that clears Fog of War and unlocks Hexes.
_Avoid_: Path, breadcrumb, trace, log

**Route**:
A planned cycling course created before or during a Ride for navigation or targeting unexplored areas.
_Avoid_: Itinerary, trip plan, track (when referring to a planned line)

## Garage

**Bike**:
A bicycle registered in a Rider's garage whose cumulative distance is tracked from associated Rides.
_Avoid_: Gear, equipment, vehicle, cycle

**Maintenance Schedule**:
A distance- or time-based service reminder attached to a Bike (or its components) indicating when maintenance is due.
_Avoid_: Service log, repair alert, reminder

## External Data

**Activity Import**:
An external cycling record ingested from a third-party service or file (such as Apple Health, GPX/FIT/TCX files, bulk archives, or future hardware APIs) and converted into a Ride and Track with recorded source provenance.
_Avoid_: Sync job, upload, dump

## Social (Post-MVP)

**Rider**:
A user of the application who records Rides, completes Quests, maintains a garage of Bikes, and explores Territory.
_Avoid_: User, athlete, cyclist, account

**Friend**:
A mutually connected Rider permitted to compare Fog of War / Hex progress and join Group Rides, subject to privacy settings.
_Avoid_: Follower, contact, buddy

**Group Ride**:
A coordinated Ride undertaken together by multiple Riders, enabling shared participation and combined or compared exploration outcomes.
_Avoid_: Club event, convoy, party, meetup
