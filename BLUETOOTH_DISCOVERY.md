# Shimano Bluetooth identification

TrailPulse 0.8.0 identifies scan candidates by either of these exact 128-bit vendor service UUIDs:

| Purpose | UUID |
| --- | --- |
| Shimano advertising service | `000018ff-5348-494d-414e-4f5f424c4500` |
| Shimano telemetry service | `000018ef-5348-494d-414e-4f5f424c4500` |

The Android scanner accepts the identifiers in service UUID lists or service-data fields. It then rechecks the identifiers in each delivered result. Names are used only as display labels; a nameless match is labeled “Shimano bike.” Saved bike addresses remain available for direct reconnection.

After connecting, the app requires telemetry characteristic `00002ac1-5348-494d-414e-4f5f424c4500` inside the telemetry service before reporting a successful bike connection. A rejected device does not replace the latest successfully connected bike. This confirms the expected GATT profile, not the meaning of every payload on every Shimano generation. The existing community decoder remains unchanged.

A recorded SC-E7000 GATT inventory contains both vendor services and the telemetry characteristic. A GATT inventory alone does not prove what the device advertises before connection. The updated Android app was then tested live: its UUID-filtered scan from a disconnected state found the SC-E7000-equipped bike, and the subsequent connection verified the telemetry service and delivered live readings. The [community implementation](https://github.com/markdotai/emtb/blob/master/source/emtbDelegate.mc#L236) documents both identifiers and a captured EW-EN100 advertisement containing the `18ff` service. [Android's ScanFilter API](https://developer.android.com/reference/android/bluetooth/le/ScanFilter.Builder) supports matching advertised service UUIDs and service data.

A device that does not advertise either supported UUID will not appear in a new scan. Generic Battery Service (`180f`) and Cycling Speed and Cadence (`1816`) do not identify Shimano. Shimano manufacturer ID `0x044A` can provide another clue when advertised, but identifies the company rather than specifically a supported STEPS bike, so it is not used as a standalone match. Device Information manufacturer/model strings can help after connection where exposed. Bluetooth addresses are useful for saved connections but are not a universal manufacturer identifier.

## Observed name families

There is no exhaustive list of possible Bluetooth names. [Shimano's professional application manual](https://si.shimano.com/da/pdfs/um/7J4WA/UM-7J4WA-023-ENG.pdf) allows the Bluetooth LE name to be customized (up to eight alphanumeric characters). Shimano's [firmware history](https://bike.shimano.com/en-UK/products/apps/firmware-update.html) also documents adding the final three serial-number characters to displayed names on several STEPS units.

| Observed prefix | Wireless unit | Evidence / qualification |
| --- | --- | --- |
| `SCE7000` | SC-E7000 | Hardware observation: SCE7000 followed by a three-character suffix |
| `SCE6100` | SC-E6100 | [Official E-TUBE RIDE manual](https://si.shimano.com/en/pdfs/um/7J50A/UM-7J50A-006-ENG.pdf) |
| `SCEM800` | SC-EM800 | [First-hand E-TUBE test screenshots](https://www.mtbcult.it/test/come-va-aggiornamento-shimano-per-ep801/) |
| `EWEN100` | EW-EN100 | [Official E-TUBE PROJECT manual](https://bike.shimano.com/content/dam/one-website/common/products/apps/e-tube-project-cyclist/image/UM-7J4MA-003-ENG.pdf) |
| `SWEN600` | SW-EN600-L | [Mondraker Crusher manual](https://mondraker.com/storage/resources/faq/6797823f21dea179789554-manual-crusher-2024.pdf), connection screenshot; the observed prefix omits the L |
| `SCE8000` | SC-E8000 | [eMax developer documentation](https://www.emax-tuning.com/brief_intro_to_eMaxMobileApp.pdf); Bluetooth configuration support does not establish ride-telemetry compatibility |

Shimano explicitly [excludes SC-E8000 from E-TUBE RIDE compatibility](https://bike.shimano.com/support-and-service/faq/ERI0A.html). Do not infer live telemetry support merely from a Bluetooth name. Other Shimano Di2 derailleurs, wireless units and power meters also use Bluetooth; a list of model numbers is not a verified list of their advertised names. See the [official Bluetooth connection guide](https://si.shimano.com/en/pdfs/um/7J4MW/UM-7J4MW-008-ENG.pdf).
