-- copy this file into the Personal Lua Plugins folder
--   (Help > About Wireshark > Folders) and restart
-- Use: packets to or from UDP port 6767 are decoded as PKS. For a server on another port,
--   change Preferences > Protocols > PKS > Server port, or right click a packet, Decode As,
--   UDP port = the server's port, PKS. The server port tells the direction,
--   and the direction decides how the type code is read.

local pks = Proto("pks", "PKS Sensor Protocol")

-- Wire format

local SEQUENCE_BITS = 3
local SENSOR_TYPE_BITS = 2
local TOKEN_BITS = 31
local REJECT_REASON_BITS = 3
local CRC_BYTES = 4

-- Type codes are prefix free and differ per direction
local CLIENT_TO_SERVER_TYPES = { ["0"] = "DATA", ["10"] = "REGISTER", ["11"] = "ACK" }
local SERVER_TO_CLIENT_TYPES = { ["0"] = "ACK", ["10"] = "KEEPALIVE", ["110"] = "RETRANSMIT", ["111"] = "REJECT" }

-- Sensor id is a length prefix followed by the id
local SENSOR_ID_FORMS = {
    ["0"]  = { bits = 4,  name = "short" },
    ["10"] = { bits = 11, name = "medium" },
    ["11"] = { bits = 27, name = "long" },
}

-- Fields after the sensor id, per message type
local MESSAGE_BODIES = {
    REGISTER   = {},
    ACK        = { "token", "ack_for" },
    KEEPALIVE  = { "token" },
    RETRANSMIT = { "token", "ack_for" },
    REJECT     = { "ack_for", "reason" },
    DATA       = { "token", "payload" },
}

local SENSOR_TYPES = {
    [0] = "ThermoNode",
    [1] = "WindSense",
    [2] = "RainDetect",
    [3] = "AirQuality",
}

-- The code is the position in the RejectReason enum
local REJECT_REASONS = {
    [0] = "INVALID_TOKEN",
    [1] = "MALFORMED",
    [2] = "UNKNOWN_SENSOR",
    [3] = "SENSOR_ID_IN_USE",
    [4] = "SENSOR_TYPE_MISMATCH",
    [5] = "ENDPOINT_MISMATCH",
    [6] = "UNEXPECTED_MESSAGE",
}

-- Fields, the filter names match the keys in the server log

local f = {
    direction   = ProtoField.string("pks.direction", "Direction"),
    type        = ProtoField.string("pks.type", "Message type"),
    seq         = ProtoField.uint8("pks.seq", "Sequence"),
    sensor_type = ProtoField.uint8("pks.sensor_type", "Sensor type", base.DEC, SENSOR_TYPES),
    sensor_id_length = ProtoField.uint8("pks.sensor_id_length", "Sensor id length"),
    sensor_id   = ProtoField.uint32("pks.sensor_id", "Sensor id"),
    token       = ProtoField.uint32("pks.token", "Token"),
    ack_for     = ProtoField.uint8("pks.ack_for", "Ack for sequence"),
    reason      = ProtoField.uint8("pks.reason", "Reject reason", base.DEC, REJECT_REASONS),
    payload     = ProtoField.none("pks.payload", "Payload"),
    padding     = ProtoField.uint8("pks.padding", "Padding"),
    crc         = ProtoField.uint32("pks.crc", "CRC32", base.HEX),

    temperature       = ProtoField.double("pks.temperature", "Temperature"),
    humidity          = ProtoField.double("pks.humidity", "Humidity"),
    dew_point         = ProtoField.double("pks.dew_point", "Dew point"),
    pressure          = ProtoField.double("pks.pressure", "Pressure"),
    wind_speed        = ProtoField.double("pks.wind_speed", "Wind speed"),
    wind_gust         = ProtoField.double("pks.wind_gust", "Wind gust"),
    wind_direction    = ProtoField.uint16("pks.wind_direction", "Wind direction"),
    turbulence        = ProtoField.double("pks.turbulence", "Turbulence"),
    rainfall          = ProtoField.double("pks.rainfall", "Rainfall"),
    soil_moisture     = ProtoField.double("pks.soil_moisture", "Soil moisture"),
    flood_risk        = ProtoField.uint8("pks.flood_risk", "Flood risk"),
    rain_duration     = ProtoField.uint8("pks.rain_duration", "Rain duration"),
    co2               = ProtoField.uint16("pks.co2", "CO2"),
    ozone             = ProtoField.double("pks.ozone", "Ozone"),
    air_quality_index = ProtoField.uint16("pks.air_quality_index", "Air quality index"),
}
pks.fields = f

local e = {
    too_short   = ProtoExpert.new("pks.too_short", "Datagram is too short to hold a message and a CRC32",
                                  expert.group.MALFORMED, expert.severity.ERROR),
    truncated   = ProtoExpert.new("pks.truncated", "Datagram ends inside a field",
                                  expert.group.MALFORMED, expert.severity.ERROR),
    bad_padding = ProtoExpert.new("pks.bad_padding", "Padding bits must be zero",
                                  expert.group.MALFORMED, expert.severity.WARN),
    trailing    = ProtoExpert.new("pks.trailing", "Whole bytes left after the message",
                                  expert.group.MALFORMED, expert.severity.WARN),
    bad_crc     = ProtoExpert.new("pks.bad_crc", "CRC32 does not match",
                                  expert.group.CHECKSUM, expert.severity.ERROR),
}
pks.experts = e

-- field, width in bits, decimal places, offset.
-- Shown value = (raw + offset) / 10^places
local PAYLOADS = {
    [0] = { -- ThermoNode, 47 bits
        { f.temperature, 11, 1, -500 },
        { f.humidity, 10, 1, 0 },
        { f.dew_point, 11, 1, -500 },
        { f.pressure, 15, 2, 80000 },
    },
    [1] = { -- WindSense, 32 bits
        { f.wind_speed, 9, 1, 0 },
        { f.wind_gust, 10, 1, 0 },
        { f.wind_direction, 9, 0, 0 },
        { f.turbulence, 4, 1, 0 },
    },
    [2] = { -- RainDetect, 31 bits
        { f.rainfall, 13, 1, 0 },
        { f.soil_moisture, 10, 1, 0 },
        { f.flood_risk, 2, 0, 0 },
        { f.rain_duration, 6, 0, 0 },
    },
    [3] = { -- AirQuality, 35 bits
        { f.co2, 13, 0, 300 },
        { f.ozone, 13, 1, 0 },
        { f.air_quality_index, 9, 0, 0 },
    },
}

-- Bit reader over the message content (everything before the CRC)


-- Raised when a field runs past the end of the content
local TRUNCATED = {}

local BitReader = {}
BitReader.__index = BitReader

function BitReader.new(range)
    return setmetatable({ range = range, pos = 0, limit = range:len() * 8 }, BitReader)
end

function BitReader:remaining()
    return self.limit - self.pos
end

function BitReader:read(width)
    if width > self:remaining() then error(TRUNCATED) end
    local value = self.range:bitfield(self.pos, width)
    self.pos = self.pos + width
    return value
end

-- Bytes holding the bits from start up to the current position, so a click highlights them
function BitReader:bytes_since(start)
    local first = start // 8
    local last = (self.pos - 1) // 8
    return self.range:range(first, last - first + 1)
end

-- " [bits 3-5]" for the bits from start up to the current position
function BitReader:span_since(start)
    return string.format(" [bits %d-%d]", start, self.pos - 1)
end

-- Field readers, each one reads its bits and adds an item to the tree

-- Reads a prefix code one bit at a time until it matches a key of codes.
local function read_prefix(bits, codes)
    local code = ""
    while codes[code] == nil do
        code = code .. (bits:read(1) == 1 and "1" or "0")
    end
    return code, codes[code]
end

local function add_number(tree, bits, field, width)
    local start = bits.pos
    local value = bits:read(width)
    tree:add(field, bits:bytes_since(start), value):append_text(bits:span_since(start))
    return value
end

local function add_type(tree, bits, to_server)
    local start = bits.pos
    local code, name = read_prefix(bits, to_server and CLIENT_TO_SERVER_TYPES or SERVER_TO_CLIENT_TYPES)
    tree:add(f.type, bits:bytes_since(start), name):append_text(" (code " .. code .. ")" .. bits:span_since(start))
    return name
end

local function add_sensor_id(tree, bits)
    local start = bits.pos
    local prefix, form = read_prefix(bits, SENSOR_ID_FORMS)
    tree:add(f.sensor_id_length, bits:bytes_since(start), form.bits)
        :append_text(string.format(" bits (prefix %s, %s form)%s", prefix, form.name, bits:span_since(start)))
    return add_number(tree, bits, f.sensor_id, form.bits)
end

-- The label shows the value with its decimal places (21.0, 1013.25), the field keeps the number for filters
local function add_payload_value(tree, bits, field, width, places, offset)
    local start = bits.pos
    local raw = bits:read(width)
    local value = raw + offset
    if places > 0 then value = value / 10 ^ places end
    local label = string.format("%s: %." .. places .. "f (raw %d)%s", field.name, value, raw, bits:span_since(start))
    tree:add(field, bits:bytes_since(start), value, label)
end

local function add_payload(tree, bits, sensor_type)
    local start = bits.pos
    local payload_tree = tree:add(f.payload, bits.range:range(start // 8, 1))
    for _, row in ipairs(PAYLOADS[sensor_type]) do
        add_payload_value(payload_tree, bits, table.unpack(row))
    end
    payload_tree:set_len(bits:bytes_since(start):len())
    payload_tree:append_text(": " .. SENSOR_TYPES[sensor_type] .. bits:span_since(start))
end

-- Readers for the names in MESSAGE_BODIES. A returned value goes into the Info column.
local BODY_FIELDS = {
    token = function(tree, bits)
        return add_number(tree, bits, f.token, TOKEN_BITS)
    end,
    ack_for = function(tree, bits)
        return add_number(tree, bits, f.ack_for, SEQUENCE_BITS)
    end,
    reason = function(tree, bits)
        return REJECT_REASONS[add_number(tree, bits, f.reason, REJECT_REASON_BITS)]
    end,
    payload = function(tree, bits, sensor_type)
        add_payload(tree, bits, sensor_type)
    end,
}

-- Message, padding and CRC

-- Reads the whole message and returns a one line summary
local function dissect_message(tree, bits, to_server)
    local type_name = add_type(tree, bits, to_server)
    local seq = add_number(tree, bits, f.seq, SEQUENCE_BITS)
    local sensor_type = add_number(tree, bits, f.sensor_type, SENSOR_TYPE_BITS)
    local sensor_id = add_sensor_id(tree, bits)

    local summary = string.format("%s seq=%d %s:%d", type_name, seq, SENSOR_TYPES[sensor_type], sensor_id)
    for _, name in ipairs(MESSAGE_BODIES[type_name]) do
        local value = BODY_FIELDS[name](tree, bits, sensor_type)
        if value ~= nil then summary = summary .. " " .. name .. "=" .. value end
    end
    return summary
end

-- Content is zero padded to a whole byte, anything longer is left over data
local function add_padding(tree, bits)
    local count = bits:remaining()
    if count == 0 then return end
    if count >= 8 then
        tree:add_proto_expert_info(e.trailing, string.format("%d bits left after the message", count))
        return
    end
    local start = bits.pos
    local value = bits:read(count)
    local item = tree:add(f.padding, bits:bytes_since(start), count):append_text(" bits" .. bits:span_since(start))
    if value ~= 0 then item:add_proto_expert_info(e.bad_padding) end
end

-- CRC32 via direct calculation, translated from CRC32.java by Sedgewick and Wayne,
local function crc32(bytes)
    local crc = 0xFFFFFFFF       -- initial contents of LFBSR
    local poly = 0xEDB88320      -- reverse polynomial

    for j = 0, bytes:len() - 1 do
        local b = bytes:get_index(j)
        local temp = (crc ~ b) & 0xff

        -- read 8 bits one at a time
        for i = 0, 7 do
            if (temp & 1) == 1 then temp = (temp >> 1) ~ poly
            else                    temp = (temp >> 1) end
        end
        crc = (crc >> 8) ~ temp
    end

    -- flip bits
    crc = crc ~ 0xffffffff
    return crc
end

-- Entry point and registration

function pks.dissector(tvb, pinfo, tree)
    pinfo.cols.protocol = pks.name
    local root = tree:add(pks, tvb())

    -- match_uint is the port this dissector was registered for, which is the server port
    local to_server = pinfo.dst_port == pinfo.match_uint
    local direction = to_server and "client to server" or "server to client"
    root:add(f.direction, tvb:range(0, 0), direction):set_generated()

    if tvb:len() <= CRC_BYTES then
        root:add_proto_expert_info(e.too_short)
        pinfo.cols.info:set("Too short")
        return tvb:len()
    end

    local content = tvb:range(0, tvb:len() - CRC_BYTES)
    local bits = BitReader.new(content)
    local read_ok, summary = pcall(dissect_message, root, bits, to_server)
    if read_ok then
        add_padding(root, bits)
    elseif summary == TRUNCATED then
        root:add_proto_expert_info(e.truncated)
        summary = "Truncated message"
    else
        error(summary, 0)
    end

    -- The last 4 bytes are the CRC32 of the content, big endian
    local crc_range = tvb:range(content:len(), CRC_BYTES)
    local crc_item = root:add(f.crc, crc_range)
    local expected = crc32(content:bytes())
    if crc_range:uint() == expected then
        crc_item:append_text(" [correct]")
    else
        crc_item:append_text(string.format(" [incorrect, expected 0x%08x]", expected))
        crc_item:add_proto_expert_info(e.bad_crc)
        summary = summary .. " [bad CRC32]"
    end
    pinfo.cols.info:set(summary)
    root:append_text(", " .. direction .. ", " .. summary)
    return tvb:len()
end

-- Packets to or from the server port are PKS, the port can be changed in the preferences
pks.prefs.server_port = Pref.uint("Server port", 6767, "UDP port the PKS server is bound to")

local udp_port = DissectorTable.get("udp.port")
local registered_port = pks.prefs.server_port
udp_port:add(registered_port, pks)

function pks.prefs_changed()
    udp_port:remove(registered_port, pks)
    registered_port = pks.prefs.server_port
    udp_port:add(registered_port, pks)
end
