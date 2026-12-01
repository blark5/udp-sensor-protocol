"""Size of one average measurement (DATA) message: this protocol vs CoAP carrying the same reading.

Same method as the report: every field at the mean of its range, averaged over the four sensor types.
Run: python3 docs/size_comparison.py
"""
import json

# Mean value of every field, per sensor type (report, Table 10)
READINGS = {
    "ThermoNode": {"temperature": 5.0, "humidity": 50.0, "dew_point": 5.0, "pressure": 950.0},
    "WindSense": {"wind_speed": 25.0, "wind_gust": 35.0, "wind_direction": 180, "turbulence": 0.5},
    "RainDetect": {"rainfall": 250.0, "soil_moisture": 50.0, "flood_risk": 2, "rain_duration": 30},
    "AirQuality": {"co2": 2650, "ozone": 250.0, "air_quality_index": 250},
}
PAYLOAD_BITS = {"ThermoNode": 47, "WindSense": 32, "RainDetect": 31, "AirQuality": 35}  # report, Table 7
OUR_DATA_BYTES = {"ThermoNode": 16, "WindSense": 14, "RainDetect": 14, "AirQuality": 14}  # report, Table 10

# CoAP (RFC 7252) framing before the payload, kept as small as possible:
# 4 B fixed header + 4 B token (same job as our session token) + Uri-Path option "s" (2 B)
# + Content-Format option (2 B) + payload marker 0xFF (1 B). CoAP has no checksum of its own.
COAP_FRAMING = 4 + 4 + 2 + 2 + 1  # 13 B


def compact_json(values):
    return json.dumps(values, separators=(",", ":"))


def senml_json(values):  # RFC 8428, names and values only (no units, no base name)
    return json.dumps([{"n": name, "v": value} for name, value in values.items()], separators=(",", ":"))


def coap_sizes(sensor, values):
    return {
        "CoAP + the same bit-packed payload": COAP_FRAMING + (PAYLOAD_BITS[sensor] + 7) // 8,
        "CoAP + compact JSON": COAP_FRAMING + len(compact_json(values)),
        "CoAP + SenML-JSON": COAP_FRAMING + len(senml_json(values)),
    }


def average(numbers):
    return sum(numbers) / len(numbers)


ours = average(list(OUR_DATA_BYTES.values()))
rows = {"This protocol (token + CRC-32 included)": ours}
per_sensor = [coap_sizes(sensor, values) for sensor, values in READINGS.items()]
for name in per_sensor[0]:
    rows[name] = average([sizes[name] for sizes in per_sensor])

print(f"{'message (average over 4 sensor types)':42} {'bytes':>7} {'vs ours':>8}")
for name, size in rows.items():
    print(f"{name:42} {size:7.2f} {size / ours:7.1f}x")
