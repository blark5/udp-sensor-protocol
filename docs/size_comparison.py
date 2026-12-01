"""Byte-exact size of one DATA reading: PKS binary vs CoAP (RFC 7252) and MQTT-SN carrying common payload encodings.

Same method as the PKS report (Table 10): every field at the mean of its range, averaged over the 4 sensor types.
Assumptions favour CoAP/MQTT-SN: 1-character Uri-Path, no SenML units or base name, no CRC, no security layer.
"""
import json
import math
import struct

SENSORS = {  # (field, mean value, min, step) from the PKS report
    "ThermoNode": [("temperature", 5.0, -50.0, 0.1), ("humidity", 50.0, 0.0, 0.1),
                   ("dew_point", 5.0, -50.0, 0.1), ("pressure", 950.00, 800.0, 0.01)],
    "WindSense": [("wind_speed", 25.0, 0.0, 0.1), ("wind_gust", 35.0, 0.0, 0.1),
                  ("wind_direction", 180, 0, 1), ("turbulence", 0.5, 0.0, 0.1)],
    "RainDetect": [("rainfall", 250.0, 0.0, 0.1), ("soil_moisture", 50.0, 0.0, 0.1),
                   ("flood_risk", 2, 0, 1), ("rain_duration", 30, 0, 1)],
    "AirQuality": [("co2", 2650, 300, 1), ("ozone", 250.0, 0.0, 0.1), ("air_quality_index", 250, 0, 1)],
}
PKS_DATA = {"ThermoNode": 16, "WindSense": 14, "RainDetect": 14, "AirQuality": 14}  # report, Table 10
PAYLOAD_BITS = {"ThermoNode": 47, "WindSense": 32, "RainDetect": 31, "AirQuality": 35}


# --- minimal CBOR (RFC 8949), shortest encodings ---
def _head(major, n):
    if n < 24: return bytes([major << 5 | n])
    for ai, fmt in ((24, ">B"), (25, ">H"), (26, ">I"), (27, ">Q")):
        if n < 1 << (8 * struct.calcsize(fmt)): return bytes([major << 5 | ai]) + struct.pack(fmt, n)


def cbor(x):
    if isinstance(x, bool): raise TypeError
    if isinstance(x, int): return _head(0, x) if x >= 0 else _head(1, -1 - x)
    if isinstance(x, float):
        if x.is_integer() and abs(x) < 2**53: return cbor(int(x))  # a CBOR encoder may emit integral floats as ints
        for fmt, ai in ((">e", 25), (">f", 26)):
            try:
                if struct.unpack(fmt, struct.pack(fmt, x))[0] == x: return bytes([0xE0 | ai]) + struct.pack(fmt, x)
            except OverflowError: pass
        return b"\xfb" + struct.pack(">d", x)
    if isinstance(x, str): b = x.encode(); return _head(3, len(b)) + b
    if isinstance(x, list): return _head(4, len(x)) + b"".join(map(cbor, x))
    if isinstance(x, dict): return _head(5, len(x)) + b"".join(cbor(k) + cbor(v) for k, v in x.items())
    raise TypeError(type(x))


def payloads(fields):
    return {
        "same bit-packed payload": math.ceil(PAYLOAD_BITS_CUR / 8),
        "CBOR array of scaled ints": len(cbor([round((v - lo) / st) for _, v, lo, st in fields])),
        "CBOR map {name: value}": len(cbor({n: v for n, v, _, _ in fields})),
        "compact JSON {name: value}": len(json.dumps({n: v for n, v, _, _ in fields}, separators=(",", ":"))),
        "SenML-CBOR (n, v only)": len(cbor([{0: n, 2: v} for n, v, _, _ in fields])),
        "SenML-JSON (n, v only)": len(json.dumps([{"n": n, "v": v} for n, v, _, _ in fields], separators=(",", ":"))),
    }


# CoAP: 4 B fixed header + 4 B token (same role as the PKS session token) + Uri-Path "s" (1+1 B)
# + Content-Format (1+1 B) + payload marker 0xFF (1 B). No checksum beyond UDP's.
COAP_OVERHEAD = 4 + 4 + 2 + 2 + 1
# MQTT-SN PUBLISH (QoS 1): Length 1 + MsgType 1 + Flags 1 + TopicId 2 + MsgId 2. No token, no checksum.
MQTTSN_OVERHEAD = 7

rows = {}
for name, fields in SENSORS.items():
    PAYLOAD_BITS_CUR = PAYLOAD_BITS[name]
    for enc, size in payloads(fields).items():
        rows.setdefault(f"CoAP + {enc}", []).append(COAP_OVERHEAD + size)
        rows.setdefault(f"MQTT-SN + {enc}", []).append(MQTTSN_OVERHEAD + size)
    rows.setdefault("PKS (this project), incl. 31-bit token + CRC-32", []).append(PKS_DATA[name])

pks = sum(PKS_DATA.values()) / 4
print(f"{'message (avg over 4 sensor types)':58} {'L7 B':>6} {'vs PKS':>7} {'L2 frame B':>10}")
for k, v in sorted(rows.items(), key=lambda kv: sum(kv[1])):
    avg = sum(v) / len(v)
    l2 = sum(max(46, s + 28) + 18 for s in v) / len(v)  # + UDP 8 + IPv4 20, Ethernet min payload 46, +14 hdr +4 FCS
    print(f"{k:58} {avg:6.2f} {avg / pks:6.1f}x {l2:10.1f}")
