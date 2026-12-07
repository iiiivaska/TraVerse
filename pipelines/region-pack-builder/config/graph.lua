local ROAD_CLASS = {
  motorway = 0,
  motorway_link = 0,
  trunk = 1,
  trunk_link = 1,
  primary = 2,
  primary_link = 2,
  secondary = 3,
  secondary_link = 3,
  tertiary = 4,
  tertiary_link = 4,
  unclassified = 5,
  residential = 6,
  residential_link = 6,
}

local DEFAULT_SPEED = {
  [0] = 105,
  [1] = 90,
  [2] = 75,
  [3] = 60,
  [4] = 50,
  [5] = 40,
  [6] = 35,
  [7] = 25,
}

local SERVICE_USE = {
  driveway = 4,
  alley = 5,
  parking_aisle = 6,
  emergency_access = 7,
  ["drive-through"] = 8,
}

local BLOCKED_HIGHWAYS = {
  motorway = true,
  motorway_link = true,
  proposed = true,
  construction = true,
  bus_guideway = true,
  raceway = true,
  steps = true,
  ladder = true,
  elevator = true,
  platform = true,
}

local TRUNK_HIGHWAYS = {
  trunk = true,
  trunk_link = true,
}

local CYCLEWAY_LEVEL = {
  shared_lane = 1,
  share_busway = 1,
  lane = 2,
  opposite_lane = 2,
  track = 3,
  opposite_track = 3,
}

local IMPASSABLE_SAC_SCALE = {
  mountain_hiking = true,
  demanding_mountain_hiking = true,
  alpine_hiking = true,
  demanding_alpine_hiking = true,
  difficult_alpine_hiking = true,
}

local IMPASSABLE_SURFACE = {
  impassable = true,
  sand = true,
  mud = true,
  ice = true,
  snow = true,
}

local ALLOWED_HIGHWAYS = {
  cycleway = true,
  living_street = true,
  residential = true,
  residential_link = true,
  unclassified = true,
  tertiary = true,
  tertiary_link = true,
  secondary = true,
  secondary_link = true,
  primary = true,
  primary_link = true,
  trunk = true,
  trunk_link = true,
  track = true,
  path = true,
  bridleway = true,
  service = true,
  road = true,
  footway = true,
  pedestrian = true,
}

local RESTRICTION_ENUM = {
  no_left_turn = 0,
  no_right_turn = 1,
  no_straight_on = 2,
  no_u_turn = 3,
  only_right_turn = 4,
  only_left_turn = 5,
  only_straight_on = 6,
  no_entry = 7,
  no_exit = 8,
  no_turn = 9,
}

local function bor2(a, b)
  if bit and bit.bor then
    return bit.bor(a, b)
  end
  local res, p = 0, 1
  local x, y = a, b
  while x > 0 or y > 0 do
    local rx, ry = x % 2, y % 2
    if rx == 1 or ry == 1 then
      res = res + p
    end
    x = math.floor(x / 2)
    y = math.floor(y / 2)
    p = p * 2
  end
  return res
end

local function parse_maxspeed_kmh(raw)
  if not raw then
    return nil
  end
  local s = tostring(raw)
  local num = tonumber(string.match(s, "^(%d+)"))
  if not num then
    return nil
  end
  if string.find(s, "mph", 1, true) then
    return math.floor(num * 1.60934 + 0.5)
  end
  return num
end

local function cycleway_level(kv)
  local best = 0
  for _, key in ipairs({"cycleway", "cycleway:both", "cycleway:left", "cycleway:right"}) do
    local lvl = CYCLEWAY_LEVEL[kv[key]]
    if lvl and lvl > best then
      best = lvl
    end
  end
  return best
end

local function zero_non_bike_access(kv)
  kv["auto_forward"] = "false"
  kv["auto_backward"] = "false"
  kv["truck_forward"] = "false"
  kv["truck_backward"] = "false"
  kv["bus_forward"] = "false"
  kv["bus_backward"] = "false"
  kv["taxi_forward"] = "false"
  kv["taxi_backward"] = "false"
  kv["hov_forward"] = "false"
  kv["hov_backward"] = "false"
  kv["moped_forward"] = "false"
  kv["moped_backward"] = "false"
  kv["motorcycle_forward"] = "false"
  kv["motorcycle_backward"] = "false"
  kv["pedestrian_forward"] = "false"
  kv["pedestrian_backward"] = "false"
  kv["emergency_forward"] = "false"
  kv["emergency_backward"] = "false"
end

function ways_proc(kv, nokeys)
  if nokeys == 0 then
    return 1, kv, 0, 0
  end

  local highway = kv["highway"]
  if not highway or BLOCKED_HIGHWAYS[highway] or not ALLOWED_HIGHWAYS[highway] then
    return 1, kv, 0, 0
  end

  if kv["area"] == "yes" then
    return 1, kv, 0, 0
  end

  local bicycle = kv["bicycle"]
  local access = kv["access"]
  local sac_scale = kv["sac_scale"]
  local surface = kv["surface"]
  local mtb_scale = tonumber(kv["mtb:scale"])
  local explicit_bike = (bicycle == "yes" or bicycle == "designated" or bicycle == "permissive")
  local cl_level = cycleway_level(kv)
  local protected = (cl_level > 0)

  if bicycle == "no" or bicycle == "private" or bicycle == "use_sidepath" then
    return 1, kv, 0, 0
  end

  if (access == "no" or access == "private" or kv["impassable"] == "yes") and not explicit_bike then
    return 1, kv, 0, 0
  end

  if sac_scale and IMPASSABLE_SAC_SCALE[sac_scale] then
    return 1, kv, 0, 0
  end

  if mtb_scale and mtb_scale >= 3 then
    return 1, kv, 0, 0
  end

  if surface and IMPASSABLE_SURFACE[surface] and bicycle ~= "designated" then
    return 1, kv, 0, 0
  end

  if (highway == "footway" or highway == "pedestrian" or highway == "bridleway") and not explicit_bike then
    return 1, kv, 0, 0
  end

  -- INVARIANT (#25 / ADR-002): strip bike_access on unprotected highway=trunk corridors
  if TRUNK_HIGHWAYS[highway] and not protected and not explicit_bike then
    return 1, kv, 0, 0
  end

  local oneway = kv["oneway"]
  local oneway_bike = kv["oneway:bicycle"]
  local junction = kv["junction"]
  local is_roundabout = (junction == "roundabout" or junction == "circular")
  if is_roundabout then
    kv["roundabout"] = "true"
  end

  local bike_forward = "true"
  local bike_backward = "true"
  local bike_contraflow = (
    kv["cycleway"] == "opposite_lane"
    or kv["cycleway"] == "opposite_track"
  )

  -- INVARIANT (Valhalla 3.9.3 graph.lua): oneway:bicycle takes precedence; roundabout/circular implies oneway
  local implicit_oneway = is_roundabout and oneway ~= "no" and oneway ~= "0" and oneway ~= "false"
  if oneway_bike == "yes" or oneway_bike == "1" or oneway_bike == "true" then
    bike_forward = "true"
    bike_backward = "false"
  elseif oneway_bike == "-1" then
    bike_forward = "false"
    bike_backward = "true"
  elseif oneway_bike == "no" or oneway_bike == "0" or oneway_bike == "false" then
    bike_forward = "true"
    bike_backward = "true"
  elseif oneway == "yes" or oneway == "1" or oneway == "true" or implicit_oneway then
    bike_backward = bike_contraflow and "true" or "false"
  elseif oneway == "-1" then
    bike_forward = "false"
  end

  zero_non_bike_access(kv)
  kv["bike_forward"] = bike_forward
  kv["bike_backward"] = bike_backward

  local rc = ROAD_CLASS[highway] or 7
  kv["road_class"] = rc
  kv["default_speed"] = DEFAULT_SPEED[rc]

  local speed_kmh = parse_maxspeed_kmh(kv["maxspeed"])
  if speed_kmh then
    kv["max_speed"] = speed_kmh
  end

  local lanes = tonumber(kv["lanes"]) or 0
  local bike_lane = cl_level
  if highway == "cycleway" and bike_lane < 3 then
    bike_lane = 3
  end

  -- WHY (#25 E-3): strip shoulder/cycle_lane hints on high-speed unprotected primary arterials (>=60 km/h or >=3 lanes)
  if (highway == "primary" or highway == "primary_link") and not protected and not explicit_bike then
    if (speed_kmh and speed_kmh >= 60) or lanes >= 3 then
      bike_lane = 0
      kv["shoulder_right"] = "false"
      kv["shoulder_left"] = "false"
    end
  end

  kv["cycle_lane_forward"] = bike_lane
  kv["cycle_lane_backward"] = bike_lane

  local use = SERVICE_USE[kv["service"]]
  if highway == "cycleway" then
    use = 20
  elseif highway == "track" then
    use = 3
  elseif highway == "living_street" then
    use = 10
  elseif highway == "path" then
    use = 27
  elseif highway == "bridleway" then
    use = 29
  elseif highway == "footway" then
    use = 25
  elseif highway == "pedestrian" then
    use = 28
  elseif use == nil and highway == "service" then
    use = 11
  elseif use == nil then
    use = 0
  end
  if kv["bicycle_road"] == "yes" or kv["cyclestreet"] == "yes" then
    use = 12
  end
  kv["use"] = use

  if access == "private" or access == "destination" then
    kv["private"] = "true"
  else
    kv["private"] = "false"
  end

  local bike_mask = 0
  if kv["ncn_ref"] or kv["ncn"] == "yes" then
    bike_mask = bor2(bike_mask, 1)
  end
  if kv["rcn_ref"] or kv["rcn"] == "yes" then
    bike_mask = bor2(bike_mask, 2)
  end
  if kv["lcn_ref"] or kv["lcn"] == "yes" then
    bike_mask = bor2(bike_mask, 4)
  end
  if kv["mtb"] == "yes" then
    bike_mask = bor2(bike_mask, 8)
  end
  kv["bike_network_mask"] = bike_mask

  -- INVARIANT (Valhalla LuaTagTransform): ways_proc must return 4 values (filter, kv, poly, roads)
  return 0, kv, 0, 0
end

function nodes_proc(kv, nokeys)
  local bike = 4
  local tagged = 0
  local barrier = kv["barrier"]

  if kv["bicycle"] == "no" or kv["bicycle"] == "private" then
    bike = 0
    tagged = 1
  elseif kv["bicycle"] == "yes" or kv["bicycle"] == "designated" or kv["bicycle"] == "permissive" then
    bike = 4
    tagged = 1
  elseif kv["access"] == "no" or kv["access"] == "private" or kv["impassable"] == "yes" then
    bike = 0
    tagged = 1
  elseif barrier == "wall" or barrier == "fence" or barrier == "hedge" then
    bike = 0
    tagged = 1
  end

  kv["access_mask"] = bike
  kv["tagged_access"] = tagged
  kv["private"] = (kv["access"] == "private" and "true" or "false")
  return 0, kv
end

function rels_proc(kv, nokeys)
  if kv["type"] == "connectivity" then
    return 0, kv
  end

  if kv["type"] == "restriction" then
    local r = RESTRICTION_ENUM[kv["restriction:bicycle"]] or RESTRICTION_ENUM[kv["restriction"]]
    -- INVARIANT (Valhalla pbfgraphparser.cc): clear raw string restriction tags before returning numeric restriction:bicycle
    for _, key in ipairs({
      "restriction",
      "restriction:conditional",
      "restriction:probable",
      "restriction:hgv",
      "restriction:emergency",
      "restriction:taxi",
      "restriction:motorcar",
      "restriction:motorcycle",
      "restriction:bus",
      "restriction:hazmat",
      "restriction:foot",
    }) do
      kv[key] = nil
    end
    if r ~= nil then
      kv["restriction:bicycle"] = r
      return 0, kv
    end
    kv["restriction:bicycle"] = nil
    return 1, kv
  end

  if kv["type"] == "route" and (kv["route"] == "bicycle" or kv["route"] == "mtb") then
    local bike_mask = 0
    if kv["network"] == "mtb" or kv["route"] == "mtb" then
      bike_mask = 8
    end
    if kv["network"] == "ncn" then
      bike_mask = bor2(bike_mask, 1)
    elseif kv["network"] == "rcn" then
      bike_mask = bor2(bike_mask, 2)
    elseif kv["network"] == "lcn" then
      bike_mask = bor2(bike_mask, 4)
    end
    kv["bike_network_mask"] = bike_mask
    return 0, kv
  end

  return 1, kv
end

function rel_members_proc(keyvalues, keyvaluemembers, roles, membercount)
  local membersuperseeded = {}
  for i = 1, membercount do
    membersuperseeded[i] = 0
  end
  return 1, keyvalues, membersuperseeded, 0, 0, 0
end
