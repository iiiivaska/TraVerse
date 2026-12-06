# TraVerse

Cycling exploration domain covering Fog of War map discovery, hexagonal territories, route planning, ride recording, social comparison, group rides, bike maintenance, and external activity imports.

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

**Achievement**:
A milestone or badge earned by unlocking specific Hex counts, geographic areas, streaks, or exploration challenges.
_Avoid_: Trophy, medal, quest reward

## Riding & Navigation

**Ride**:
A completed or in-progress cycling session belonging to a Rider, optionally linked to a Bike and an Activity Import source.
_Avoid_: Workout, session, activity, trip

**Track**:
The recorded sequence of timestamped GPS points captured during a Ride that clears Fog of War and unlocks Hexes.
_Avoid_: Path, breadcrumb, trace, log

**Route**:
A planned cycling course created before or during a Ride for navigation or targeting unexplored areas.
_Avoid_: Itinerary, trip plan, track (when referring to a planned line)

**Group Ride**:
A coordinated Ride undertaken together by multiple Riders, enabling shared participation and combined or compared exploration outcomes.
_Avoid_: Club event, convoy, party, meetup

## Garage

**Bike**:
A bicycle registered in a Rider's garage whose cumulative distance is tracked from associated Rides.
_Avoid_: Gear, equipment, vehicle, cycle

**Maintenance Schedule**:
A distance- or time-based service reminder attached to a Bike (or its components) indicating when maintenance is due.
_Avoid_: Service log, repair alert, reminder

## External Data

**Activity Import**:
An external cycling record ingested from a third-party service or file (such as Strava, Apple Health, Android Health Connect, or GPX/FIT) and converted into a Ride and Track.
_Avoid_: Sync job, upload, dump

## Social

**Rider**:
A user of the application who records Rides, maintains a garage of Bikes, and explores Territory.
_Avoid_: User, athlete, cyclist, account

**Friend**:
A mutually connected Rider permitted to compare Fog of War / Hex progress and join Group Rides, subject to privacy settings.
_Avoid_: Follower, contact, buddy
