# UDP Sensor Protocol

A bit-packed binary protocol over UDP for battery-powered weather sensors, with a concurrent Java server,
a tester that emulates any number of sensors, and a Wireshark dissector.

- **14.5 B average measurement message**, including a 31-bit session token and a CRC-32.
  11× smaller than the JSON first version, and 5–8× smaller than CoAP carrying the same reading as JSON or
  SenML-JSON ([comparison](#size-comparison)).
- **Pipelined, concurrent server**: receiver → bounded handler pool → bounded sender queue, timers on a scheduler,
  sessions in a `ConcurrentHashMap`.
- **Reliability without TCP**: sequence numbers, ACK/timeout/retry, CRC-checked retransmission, keepalive probes,
  idle and disconnect detection, endpoint and token checks.
- **Wireshark dissector** in Lua that decodes every field bit by bit and flags bad CRCs.

Java 25 · Gradle (multi-module) · `java.util.concurrent` · SLF4J/Logback · Wireshark Lua API.
Built for the *Computer and Communication Networks* course at FIIT STU. Full write-up: [docs/report.pdf](docs/report.pdf).

## Wire format

One message = one UDP datagram of 6–19 bytes. The datagram is a bit stream (not byte-aligned); the content is
zero-padded to a whole byte and followed by a CRC-32 of everything before it.

```
| type 1–3 | seq 3 | sensor type 2 | id length 1–2 | sensor id 4/11/27 | body (per type) | pad 0–7 | CRC-32 (32) |
```

- **Prefix-free type codes per direction**: the most frequent message each way (DATA, ACK) costs 1 bit.
- **Variable-length sensor id**: ids 0–15 cost 5 bits, but up to 134 million sensors per type stay addressable.
- **Measurements as range offsets**: each value is sent as `(value − min) / step` in exactly as many bits as its
  range needs, converted through `BigDecimal` so no precision is lost. Temperature −50.0…60.0 °C in 0.1 steps is
  1,101 values → 11 bits; 21.3 °C is sent as 713.

| Sensor | Fields | Payload bits |
|---|---|---|
| ThermoNode | temperature, humidity, dew point, pressure | 47 |
| WindSense | speed, gust, direction, turbulence | 32 |
| RainDetect | rainfall, soil moisture, flood risk, duration | 31 |
| AirQuality | CO₂, ozone, air quality index | 35 |

| Message | Direction | Bytes | Purpose |
|---|---|---|---|
| REGISTER | sensor → server | 6 | ask for a session |
| ACK | both | 10 | confirms REGISTER (carries the new token) or DATA; answers KEEPALIVE |
| DATA | sensor → server | 14–16 | measurements |
| KEEPALIVE | server → sensor | 10 | probe an idle sensor |
| RETRANSMIT | server → sensor | 10 | DATA failed its CRC, send it again |
| REJECT | server → sensor | 7 | invalid token, unknown sensor, id in use, endpoint mismatch |

Example DATA (ThermoNode 1, token 12345, 21.3 °C, 55.4 %, 11.9 °C, 1013.25 hPa): 89 bits of content →
`1020000c0e564c549ae9a680` + CRC `96c84853`, 16 bytes in total.

## Server architecture

![Server pipeline: receive, decode, update, encode, send](docs/server-pipeline.png)

- The receiver only reads the socket and hands each datagram to the handler pool through a bounded queue
  (256 slots; when it is full the datagram is dropped with a warning), so reception never waits for processing.
- Handlers decode, apply the protocol rules in `SessionManager`, encode the reply and put it on the sender's bounded
  queue (256 slots).
- A single sender thread owns all writes to the socket; KEEPALIVE probes from the timer thread take the same path.
- Sessions are shared by the handler threads and the timer thread; each session is guarded by its own lock.
- Shutdown is ordered: receiver, then handlers, then sender, then callbacks, so queued packets still go out.

| Timer | Behaviour |
|---|---|
| ACK timeout (tester) | REGISTER and DATA are resent after 3 s, at most 3 transmissions |
| Automatic DATA (tester) | every 10 s per sensor |
| Idle (server) | 15 s without DATA → SENSOR IDLE, then a KEEPALIVE every 5 s |
| Disconnect (server) | 3 unanswered KEEPALIVEs (30 s after the last DATA) → token invalidated |

## Size comparison

CoAP is the standard lightweight protocol for IoT devices over UDP. The table compares one average DATA message
(every field at the mean of its range, averaged over the four sensor types, the same method as the report) with CoAP
carrying the same reading. The assumptions favour CoAP: a 4-byte token, a 1-character path, field names and values
only, and no checksum (CoAP has none of its own). Reproduce with `python3 docs/size_comparison.py`.

| Message | Bytes | vs this protocol |
|---|---|---|
| **This protocol** (31-bit token + CRC-32 included) | **14.5** | 1× |
| CoAP + the same bit-packed payload | 17.75 | 1.2× |
| CoAP + compact JSON | 79.25 | 5.5× |
| CoAP + SenML-JSON (RFC 8428) | 116.75 | 8.1× |
| JSON first version of this protocol (from the report) | 161.25 | 11.1× |

CoAP has no checksum of its own (it relies on UDP's 16-bit checksum), while every size for this protocol includes a
CRC-32; adding one to CoAP would cost another 4 B per message. CoAP's framing alone (header, token, options) takes
13 B, about the size of a whole message here, so the saving does not come from the framing: it comes from the
schema-based payload. Both sides know every field's range, so nothing
self-describing is sent. On Ethernet every binary message already fits the 64 B minimum frame, so going smaller would
not shrink the frame; the gain matters on links where bytes cost energy or airtime.

## Wireshark dissector

`lua/pks.lua` decodes both directions (the server port tells the direction, 6767 by default), all three sensor-id
forms and all four payloads with their real values. It recomputes the CRC-32 and marks mismatches, truncated
messages and non-zero padding. Filter names match the log keys, e.g. `pks.temperature > 30`.

```
PKS Sensor Protocol, client to server, DATA seq=3 WindSense:1 token=1125654329 [bad CRC32]
    Message type: DATA (code 0) [bits 0-0]
    Sequence: 3 [bits 1-3]
    ...
    CRC32: 0xc363081e [incorrect, expected 0xc3630a1e]
```

Install: copy `lua/pks.lua` into Wireshark's personal Lua plugins folder.

## Build and run

Requires JDK 25.

```bash
./gradlew :server:shadowJar :client:shadowJar
java -jar server/build/libs/server.jar     # asks for an IPv4 address and port
java -jar client/build/libs/tester.jar     # menu: add/register sensors, send custom values, corrupt the next DATA, ...
```

Server console: `sensors` (list sessions), `suppress` (withhold the next *x* DATA ACKs of a sensor, to test
retries), `logging`, `bind`, `quit`. Both programs log every message with its exact bytes to `logs/`.

## Layout

```
shared/   message model, bit-level codec, value ranges, CRC-32, UDP receiver and sender
server/   console, packet handler, session manager (tokens, timers, keepalive, ACK suppression)
client/   tester: sensor state and timers, measurements, error injection
lua/      Wireshark dissector
docs/     report (PDF) and the size comparison script
```
