local BLOCKED_HIGHWAYS = {
  motorway = true,
  motorway_link = true,
  proposed = true,
  construction = true,
  bus_guideway = true,
  raceway = true,
}

local TRUNK_HIGHWAYS = {
  trunk = true,
  trunk_link = true,
}

local CYCLEWAY_PROTECTED = {
  track = true,
  lane = true,
  opposite_lane = true,
  opposite_track = true,
  share_busway = true,
  shared_lane = true,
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

local PREFERRED_HIGHWAYS = {
  cycleway = true,
  living_street = true,
  residential = true,
  unclassified = true,
  tertiary = true,
  tertiary_link = true,
  secondary = true,
  secondary_link = true,
  track = true,
  path = true,
  bridleway = true,
}

local function parse_maxspeed_kmh(raw)
  if not raw then
    return nil
  end
  local num = tonumber(string.match(tostring(raw), "^(%d+)"))
  if not num then
    return nil
  end
  if string.find(tostring(raw), "mph", 1, true) then
    return math.floor(num * 1.60934 + 0.5)
  end
  return num
end

local function has_explicit_cycleway(kv)
  for _, key in ipairs({"cycleway", "cycleway:left", "cycleway:right", "cycleway:both"}) do
    local val = kv[key]
    if val and CYCLEWAY_PROTECTED[val] then
      return true
    end
  end
  return false
end

function init_result()
  return {
    auto_forward = false,
    auto_backward = false,
    truck_forward = false,
    truck_backward = false,
    bus_forward = false,
    bus_backward = false,
    foot_forward = false,
    foot_backward = false,
    bike_forward = false,
    bike_backward = false,
    use = 0,
    bike_network = 0,
    speed_limit = 0,
    shoulder = false,
    surface = "paved_smooth",
    sac_scale = 0,
    cycle_lane = 0,
    penalize_high_speed = false,
  }
end

function way_function(kv, result)
  result = result or init_result()
  local highway = kv["highway"]
  local bicycle = kv["bicycle"]
  local access = kv["access"]
  local sac_scale = kv["sac_scale"]
  local surface = kv["surface"]
  local mtb_scale = tonumber(kv["mtb:scale"])

  if not highway or BLOCKED_HIGHWAYS[highway] then
    result.bike_forward = false
    result.bike_backward = false
    return result
  end

  if bicycle == "no" or bicycle == "private" or bicycle == "use_sidepath" then
    result.bike_forward = false
    result.bike_backward = false
    return result
  end

  if access == "private" and bicycle ~= "yes" and bicycle ~= "designated" then
    result.bike_forward = false
    result.bike_backward = false
    return result
  end

  if sac_scale and IMPASSABLE_SAC_SCALE[sac_scale] then
    result.bike_forward = false
    result.bike_backward = false
    return result
  end

  if mtb_scale and mtb_scale >= 3 then
    result.bike_forward = false
    result.bike_backward = false
    return result
  end

  if surface and IMPASSABLE_SURFACE[surface] and bicycle ~= "designated" then
    result.bike_forward = false
    result.bike_backward = false
    return result
  end

  local protected = has_explicit_cycleway(kv)
  local explicit_bike = (bicycle == "yes" or bicycle == "designated")

  -- INVARIANT (#25 / ADR-002): strip bike_access on unprotected highway=trunk corridors
  if TRUNK_HIGHWAYS[highway] then
    if not protected and not explicit_bike then
      result.bike_forward = false
      result.bike_backward = false
      return result
    end
  end

  local oneway = kv["oneway"]
  local oneway_bike = kv["oneway:bicycle"]
  local forward = true
  local backward = true

  if oneway == "yes" or oneway == "1" or oneway == "true" then
    backward = (oneway_bike == "no") or (kv["cycleway"] == "opposite_lane") or (kv["cycleway"] == "opposite_track")
  elseif oneway == "-1" then
    forward = (oneway_bike == "no")
  end

  if highway == "steps" then
    result.bike_forward = false
    result.bike_backward = false
    return result
  end

  if highway == "footway" or highway == "pedestrian" then
    if not explicit_bike then
      result.bike_forward = false
      result.bike_backward = false
      return result
    end
  end

  local speed_kmh = parse_maxspeed_kmh(kv["maxspeed"])
  local lanes = tonumber(kv["lanes"]) or 0

  -- WHY (#25 E-3): flag high-speed unprotected primary arterials (>=60 km/h or >=3 lanes)
  if highway == "primary" or highway == "primary_link" then
    if not protected and not explicit_bike and ((speed_kmh and speed_kmh >= 60) or lanes >= 3) then
      result.penalize_high_speed = true
    end
  end

  if PREFERRED_HIGHWAYS[highway] or highway == "primary" or highway == "primary_link" or TRUNK_HIGHWAYS[highway] or explicit_bike then
    result.bike_forward = forward
    result.bike_backward = backward
  end

  if protected or highway == "cycleway" then
    result.cycle_lane = 2
  end

  if speed_kmh then
    result.speed_limit = speed_kmh
  end

  return result
end

function node_function(kv, result)
  result = result or {}
  local barrier = kv["barrier"]
  if barrier == "wall" or barrier == "fence" or barrier == "hedge" then
    result.bike_access = false
  end
  return result
end
