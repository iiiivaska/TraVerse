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

local function cycleway_side_level(kv, side_key)
  local side = CYCLEWAY_LEVEL[kv[side_key]]
  if side then
    return side
  end
  local both = CYCLEWAY_LEVEL[kv["cycleway:both"]]
  if both then
    return both
  end
  return CYCLEWAY_LEVEL[kv["cycleway"]] or 0
end

local function is_opposite_cycleway(val)
  return val == "opposite_lane" or val == "opposite_track"
end

local function has_bicycle_except(raw)
  if not raw then
    return false
  end
  for token in string.gmatch(tostring(raw), "[^;]+") do
    local norm = string.lower(string.match(token, "^%s*(.-)%s*$") or "")
    if norm == "bicycle" or norm == "bicycles" then
      return true
    end
  end
  return false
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
  local right_cl = cycleway_side_level(kv, "cycleway:right")
  local left_cl = cycleway_side_level(kv, "cycleway:left")
  local protected = (right_cl > 0 or left_cl > 0)

  if bicycle == "no" or bicycle == "private" or bicycle == "use_sidepath" then
    return 1, kv, 0, 0
  end

  if (access == "no" or access == "private" or kv["vehicle"] == "no" or kv["vehicle"] == "private" or kv["impassable"] == "yes") and not explicit_bike then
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

  -- INVARIANT (Valhalla pbfgraphparser.cc): normalize oneway/oneway_reverse to "true"/"false" so mtb:scale never re-enables blocked directions
  if bike_forward == "true" and bike_backward == "false" then
    kv["oneway"] = "true"
    kv["oneway_reverse"] = "false"
  elseif bike_forward == "false" and bike_backward == "true" then
    kv["oneway"] = "false"
    kv["oneway_reverse"] = "true"
  else
    kv["oneway"] = "false"
    kv["oneway_reverse"] = "false"
  end

  local rc = ROAD_CLASS[highway] or 7
  kv["road_class"] = rc
  kv["default_speed"] = DEFAULT_SPEED[rc]

  local speed_kmh = parse_maxspeed_kmh(kv["maxspeed"])
  if speed_kmh then
    kv["max_speed"] = speed_kmh
  end

  local lanes = tonumber(kv["lanes"]) or 0
  if highway == "cycleway" then
    if right_cl < 3 then
      right_cl = 3
    end
    if left_cl < 3 then
      left_cl = 3
    end
  end

  -- WHY (#25 E-3): strip shoulder/cycle_lane hints on high-speed unprotected primary arterials (>=60 km/h or >=3 lanes)
  if (highway == "primary" or highway == "primary_link") and not protected and not explicit_bike then
    if (speed_kmh and speed_kmh >= 60) or lanes >= 3 then
      right_cl = 0
      left_cl = 0
      kv["shoulder_right"] = "false"
      kv["shoulder_left"] = "false"
    end
  end

  kv["cycle_lane_right"] = right_cl
  kv["cycle_lane_left"] = left_cl
  if is_opposite_cycleway(kv["cycleway:right"]) or is_opposite_cycleway(kv["cycleway"]) then
    kv["cycle_lane_right_opposite"] = "true"
  end
  if is_opposite_cycleway(kv["cycleway:left"]) or is_opposite_cycleway(kv["cycleway"]) then
    kv["cycle_lane_left_opposite"] = "true"
  end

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
    local bike_r = RESTRICTION_ENUM[kv["restriction:bicycle"]]
    local generic_r = RESTRICTION_ENUM[kv["restriction"]]
    local exempt_bike = has_bicycle_except(kv["except"])
    -- INVARIANT (Valhalla pbfgraphparser.cc): clear raw string restriction tags; never copy generic restriction when except=bicycle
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
    local r = bike_r
    if r == nil and not exempt_bike then
      r = generic_r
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
