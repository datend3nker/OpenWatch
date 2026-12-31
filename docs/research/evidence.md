# Scientific evidence behind the features

What published work supports the watch- and phone-side features, and where it does not. Written
from a literature check of the code on `review`; the tables list only sources whose record
(Europe PMC or NCBI) was opened. Sources the check could not open are in
[Not verified](#not-verified).

**Read this first.**

- OpenWatch is not a medical device. Nothing here is a diagnosis, and no value is cleared by a regulator.
- Blood pressure from the pulse wave is an **experimental trend**, not a measurement. It needs a
  cuff calibration and has not passed a cuffless-device validation (ESH 2023). A pulse-wave shape
  number is not arterial stiffness.
- The sleep **stages** are estimates. They were checked against Samsung Health on one wearer
  (kappa about 0.4 to 0.5), which is agreement with another algorithm, not accuracy. They are not
  validated against polysomnography. Consumer watches themselves reach kappa 0.4 to 0.6 against it.
- HRV from a 25 Hz wrist PPG is not validated against ECG at night. Studies show agreement at rest
  and loss of agreement with movement.
- Stress, readiness and body energy are products of the app: the parts have sources, the points
  they move do not.

**Strength column.** *supported*: a peer-reviewed source backs the method, not necessarily the
constants. *concept only*: the idea is published, the app's version of it is not validated.
*app heuristic*: no published source; the number is a choice (the code says so in KDoc:
"App heuristic: no published source for ...").

The tables name the code by class; the constants live in `wear/`, `wear/recording-core/` and
`health-calculations/`. The submodule's files are not edited by this document.

## 1. Sleep

| Feature | What the app does | Supporting source(s) | Strength | Note |
|---|---|---|---|---|
| Sleep stages (light, deep, REM, awake) | Gradient-boosted trees decide each worn minute from movement, arm angle and heart rate ranked within the night. | Walch et al., Sleep 2019;42:zsz180, [10.1093/sleep/zsz180](https://doi.org/10.1093/sleep/zsz180) (Apple Watch, PSG: 90% sleep/wake, about 72% wake/NREM/REM). Altini & Kinnunen, Sensors 2021;21:4302, [10.3390/s21134302](https://doi.org/10.3390/s21134302) (Oura ring: 4-stage accuracy 79% with HR/HRV and circadian features, 57% accelerometer only). | concept only | Walch does not cover four classes. Training data are partly unverified (see below). Agreement with Samsung Health is not accuracy. |
| How good consumer stages are | Context for the above. | Chinoy et al., Sleep 2021;44:zsaa291, [10.1093/sleep/zsaa291](https://doi.org/10.1093/sleep/zsaa291) (seven devices: sensitivity 0.93 or more, wake specificity 0.18 to 0.54). Menghini et al., Sleep 2021;44:zsaa170 (PMID 32882005; how to report accuracy). Haghayegh et al., J Med Internet Res 2019;21:e16273 (PMID 31778122; stage-capable Fitbit specificity 0.58 to 0.69). Lee et al., JMIR mHealth uHealth 2023;11:e50983 (PMID 37917155; Galaxy Watch 5 kappa 0.4 to 0.6). | supported | Low wake specificity is normal for wrist devices: one-minute "awake" spots are weak evidence. Lee 2023 is the only Samsung stage check found. |
| Minimum stage bout of 3 min, awake 1 min, smoothing | Runs of deep, REM or light under 3 min join the longer neighbour. | None. AASM scores 30 s epochs and has no minimum-bout rule. | app heuristic | Chosen by the wearer against five nights of Samsung Health. |
| Sleep period window (arm angle) | Arm-angle window (HDCZA) plus a heart-rate window. | van Hees et al., Sci Rep 2018;8:12975, [10.1038/s41598-018-31266-z](https://doi.org/10.1038/s41598-018-31266-z) (C-statistic 0.86 and 0.83 against PSG). | supported | The 1.5 and 2.5 degree thresholds and the heart-rate window were tuned on own nights: app heuristic. |
| Sleep/wake from movement | Cole-Kripke weights with Webster rescoring. | Cole et al., Sleep 1992;15:461, [10.1093/sleep/15.5.461](https://doi.org/10.1093/sleep/15.5.461). Sundararajan et al., Sci Rep 2021;11:24, [10.1038/s41598-020-79217-x](https://doi.org/10.1038/s41598-020-79217-x) (wrist accelerometer, stages "difficult"). | supported | An older wrist-actigraphy method; wake detection stays weak. |
| Sleep duration and quality score | Duration bands and quality indicators with weights and zero points. | Hirshkowitz et al., Sleep Health 2015;1:40, [10.1016/j.sleh.2014.12.010](https://doi.org/10.1016/j.sleh.2014.12.010) (adults 7 to 9 h). Ohayon et al., Sleep Health 2017;3:6, [10.1016/j.sleh.2016.11.006](https://doi.org/10.1016/j.sleh.2016.11.006) (latency, awakenings, WASO, efficiency as quality indicators). | concept only | The weights and zero points are app heuristics. |
| Movement-based "LIDS" feature | LIDS (locomotor inactivity during sleep) is computed per minute. The library's default `lidsWeight` is 0; the rule-based staging path of `WearSleepEstimator` keeps 0 too until it is validated, and the tree model that restages a night with a pulse does not read it. | Winnebeck et al., Curr Biol 2018;28:49, [10.1016/j.cub.2017.11.063](https://doi.org/10.1016/j.cub.2017.11.063) (supports the feature as such). | concept only | Validation outstanding: whether a non-zero weight improves stages has not been checked on our nights (an offline comparison is planned). Do not cite it as a validated component. |
| Naps (minimum 20 min) | A nap is offered after 20 min and written only after the wearer confirms. | None. App heuristic: no published source. | app heuristic | The library's KDoc cites Brooks & Lack 2006 for the 20 min; that paper has not been read for this, so it is not used as a source here. |

## 2. HRV and stress

| Feature | What the app does | Supporting source(s) | Strength | Note |
|---|---|---|---|---|
| Night HRV | One 5-minute window of raw PPG (or Samsung inter-beat intervals) at most every 15 min, up to 24 a night, only on still minutes; RMSSD per window. | Task-force definition of RMSSD and short-term HRV; Shaffer & Ginsberg, Front Public Health 2017;5:258, [10.3389/fpubh.2017.00258](https://doi.org/10.3389/fpubh.2017.00258) (5 min is the short-term norm). Nuuttila et al., Int J Sports Physiol Perform 2022;17:1296, [10.1123/ijspp.2022-0145](https://doi.org/10.1123/ijspp.2022-0145) (nocturnal ln RMSSD reliable, ICC 0.92 to 0.97). | concept only | Not validated for 25 Hz wrist PPG at night. The gates (100 clean beats, 60% clean share, 300 to 2000 ms, 200 ms cap) are app heuristics. |
| PPG against ECG | Context for any PPG HRV. | Schafer & Vagedes, Int J Cardiol 2013;166:15 (PMID 22809539; pulse rate variability is adequate at rest, overestimates short-term variability, worse with movement). Xu et al., Sensors 2026, [10.3390/s26165192](https://doi.org/10.3390/s26165192) (RMSSD pooled error small at rest, not for sleep or free living). Garmin Elevate v4 study, Sensors 2026, [10.3390/s26206549](https://doi.org/10.3390/s26206549) (RMSSD error up to about -43% to +52% supine, trends within a person reliable). | supported | Supports the conservative gates and the "own baseline only" use. |
| Baseline in ln(RMSSD) against the wearer's own history | ln(RMSSD) per night, own SD, at least 10 nights. | Plews et al., Sports Med 2013;43:773, [10.1007/s40279-013-0071-8](https://doi.org/10.1007/s40279-013-0071-8). Kiviniemi et al., Eur J Appl Physiol 2007;101:743, [10.1007/s00421-007-0552-2](https://doi.org/10.1007/s00421-007-0552-2). Vesterinen et al., Med Sci Sports Exerc 2016;48:1347, [10.1249/MSS.0000000000000910](https://doi.org/10.1249/MSS.0000000000000910). Buchheit, Front Physiol 2014;5:73, [10.3389/fphys.2014.00073](https://doi.org/10.3389/fphys.2014.00073). | supported | Athlete training studies. A high HRV is not simply good (overreaching can raise it: Le Meur et al. 2013, PMID 24136138). |
| Daytime HRV | A 60 s window every 12 min at most, up to 40 a day, while the wrist is still; 40 clean beats. | Munoz et al., PLoS One 2015;10:e0138921, [10.1371/journal.pone.0138921](https://doi.org/10.1371/journal.pone.0138921) (ECG: 10 s RMSSD r 0.85 against 5 min, 120 s r 0.986). | concept only | ECG at rest, not wrist PPG. Compare only with the wearer's own one-minute baseline. Gap, window count and beat floor are app heuristics. |
| Resting heart rate | Lowest 30-minute night mean, 10th percentile by day as a fallback. | Quer et al., PLoS One 2020;15:e0227709, [10.1371/journal.pone.0227709](https://doi.org/10.1371/journal.pone.0227709) (large between-person and week-to-week variation). | concept only | The definition and the fallback are app heuristics. |
| Stress score and day graph | Daytime stress is estimated from MeanNN (mean beat interval) and heart rate, only for minutes at rest (no step or movement signal); RMSSD is used at night only. Plus resting-heart-rate excess, sleep and activity context; 30-minute buckets. The apps' input: the window's MeanNN is approximated as 60000 / the mean heart rate of the same 60 s window (Health Connect stores only the window's RMSSD, so the beat series never leaves the watch), never presented as measured; a window counts as moving when a Health Connect steps record with steps overlaps it, else as at rest. | Kim et al., Psychiatry Investig 2018;15:235, [10.30773/pi.2017.08.17](https://doi.org/10.30773/pi.2017.08.17) (stress: less parasympathetic activity). Castaldo et al. 2019, cited only for "RMSSD from ultra-short windows is not valid for stress" (record only; see Not verified). | concept only | The code says "app heuristic, not validated, not a clinical stress measure". Heart rate above rest is not the activity-corrected "additional heart rate" of the literature. |
| Readiness and body energy | Weighted index of HRV, resting heart rate and sleep; body energy as a TRIMP drain with sleep recharge. | Plews 2013 and Buchheit 2014 (above); Saw et al., Br J Sports Med 2016;50:281, [10.1136/bjsports-2015-094758](https://doi.org/10.1136/bjsports-2015-094758) (subjective measures often beat objective ones). | concept only | "A product design, not a published model." All band cut-offs are app heuristics. |

## 3. Recovery and skiing

| Feature | What the app does | Supporting source(s) | Strength | Note |
|---|---|---|---|---|
| Heart rate recovery (guided test) | Marks at 30 s and 1 to 5 min after a marked stop; the headline is the 1-minute drop. | Cole et al., N Engl J Med 1999;341:1351, [10.1056/NEJM199910283411804](https://doi.org/10.1056/NEJM199910283411804) (n 2428; 12 bpm or less abnormal). Watanabe et al., Circulation 2001;104:1911, [10.1161/circ.104.16.1911](https://doi.org/10.1161/circ.104.16.1911) (no cool-down; 18 bpm). Qiu et al., J Am Heart Assoc 2017;6:e005505, [10.1161/JAHA.117.005505](https://doi.org/10.1161/JAHA.117.005505) (9 cohorts, per 10 bpm less recovery HR 1.09). Pecanha et al., Clin Physiol Funct Imaging 2014;34:327, [10.1111/cpf.12102](https://doi.org/10.1111/cpf.12102) (depends on protocol). Daanen et al., Int J Sports Physiol Perform 2012;7:251, [10.1123/ijspp.7.3.251](https://doi.org/10.1123/ijspp.7.3.251). | supported | The cut-offs belong to treadmill protocols; Cole's 12 bpm is for a walking cool-down. The effort band (10 or 22 bpm), the 4 bpm cool-down rule and the 90 s segment are app heuristics. |
| Heart rate recovery after a ski run | Marks 1 and 2 min after the peak, seated on the lift. | None found. | app heuristic | The code says so: no cut-off, not comparable to the guided test. |
| Ski run and lift detection | Per-minute barometer climb and drop, steps only to exclude walking; no GPS, no accelerometer. | Azadi et al., Sensors 2022;22:5922, [10.3390/s22155922](https://doi.org/10.3390/s22155922) (smartphone IMU separates skiing from other activity). Meinke et al., Front Sports Act Living 2023;5:1157987, [10.3389/fspor.2023.1157987](https://doi.org/10.3389/fspor.2023.1157987) (one skier, proof of concept). | concept only | Both use other signals. No paper segments runs from barometer climb per minute: every threshold is an app heuristic. |
| GPS saver | 10 s fix interval; speed stale after 25 s. | Petrella et al., PLoS One 2025;20:e0327896, [10.1371/journal.pone.0327896](https://doi.org/10.1371/journal.pone.0327896) (smartphone GNSS at 1 Hz: position error about 4 to 6 m). | app heuristic | Context only; the interval is a battery choice. |

## 4. Pulse wave and blood pressure

| Feature | What the app does | Supporting source(s) | Strength | Note |
|---|---|---|---|---|
| Pulse-wave shape features | 30 s raw PPG window every 15 min by day, arm still; rise time, half-height width, b/a and (b-c)/a of the second derivative, augmentation proxy; median per window. | Takazawa et al., Hypertension 1998;32:365, [10.1161/01.hyp.32.2.365](https://doi.org/10.1161/01.hyp.32.2.365). Millasseau et al., J Hypertens 2006;24:1449, [10.1097/01.hjh.0000239277.05068.87](https://doi.org/10.1097/01.hjh.0000239277.05068.87). Charlton et al., Am J Physiol Heart Circ Physiol 2022;322:H493, [10.1152/ajpheart.00392.2021](https://doi.org/10.1152/ajpheart.00392.2021). | concept only | The method comes from finger PPG at a higher sampling rate; on the wrist at 25 Hz it is unvalidated. No validation of these features from 25 Hz wrist PPG was found. It is a shape number, not stiffness. |
| Pulse-wave confidence | Product of six factors (usable share, regularity, cleanliness, motion, count, polarity). | Orphanidou et al., IEEE J Biomed Health Inform 2015;19:832, [10.1109/JBHI.2014.2338351](https://doi.org/10.1109/JBHI.2014.2338351) (beat-level quality gates). Elgendi, Bioengineering 2016;3:21, [10.3390/bioengineering3040021](https://doi.org/10.3390/bioengineering3040021) (skewness of the waveform as a quality index; the app is being changed to use the waveform's skewness rather than the skewness of the step sizes). Finger PPG, unvalidated on wrist PPG at 25 Hz. Leys et al., J Exp Soc Psychol 2013;49:764, [10.1016/j.jesp.2013.03.013](https://doi.org/10.1016/j.jesp.2013.03.013) (MAD). | concept only | The product form, the 4x outlier weight, the squared share and the floors are app heuristics. Inverted-polarity handling has no paper. |
| Cuff-calibrated BP estimate | Pairs cuff readings with pulse-wave windows (15 min); a calibration set is complete at 3 pairs, each pair one cuff reading with its pulse-wave window (the three readings 2 min apart are the cited study's protocol, not a rule of the app), at least 10 pairs for the validation, leave-one-out check, shown only if the error is 20% below a constant baseline on systolic and diastolic. | Lee et al., Clin Hypertens 2021;27:4, [10.1186/s40885-020-00158-8](https://doi.org/10.1186/s40885-020-00158-8) (calibration against a cuff is mandatory; three readings 2 min apart). Stergiou et al., J Hypertens 2023;41:2074, [10.1097/HJH.0000000000003483](https://doi.org/10.1097/HJH.0000000000003483) (ESH validation tests, including recalibration). Stergiou et al., J Hypertens 2022;40:1449, [10.1097/HJH.0000000000003224](https://doi.org/10.1097/HJH.0000000000003224) and Mukkamala et al., Hypertension 2021;78:1161, [10.1161/HYPERTENSIONAHA.121.17747](https://doi.org/10.1161/HYPERTENSIONAHA.121.17747) (cuffless devices not recommended for clinical use). | concept only | Experimental. The gate is a feasibility screen, not an ESH validation. Pair count, 20% and 0.5 m/s2 are app heuristics. Lee's three readings are one calibration point (averaged); the 10 pairs are the app's own validation size, not Lee's. |
| BP categories | Classification by selectable guideline (ACC/AHA 130/80; ESH, ESC, ISH 140/90). | Whelton et al., Hypertension 2018;71:e13, [10.1161/HYP.0000000000000065](https://doi.org/10.1161/HYP.0000000000000065). Mancia et al., J Hypertens 2023;41:1874, [10.1097/HJH.0000000000003480](https://doi.org/10.1097/HJH.0000000000003480). | supported | Only the two DOIs were opened; the category tables were not compared. |

## 5. Wear detection

| Feature | What the app does | Supporting source(s) | Strength | Note |
|---|---|---|---|---|
| Phone-side off-wrist minutes | The off-body sensor, the charger and a pulseless run while heart rate is recorded come first. Then a still-hour rule (SD under 13 mg on two of three axes over 60 min, GGIR's default), vetoed by any pulse in the hour; without a pulse signal the stillness must last two hours. | van Hees et al., PLoS One 2011;6:e22922, [10.1371/journal.pone.0022922](https://doi.org/10.1371/journal.pone.0022922) (non-wear: SD under 3.0 mg on two of three axes over 30 min). Syed et al., Sci Rep 2020;10:5866, [10.1038/s41598-020-62821-2](https://doi.org/10.1038/s41598-020-62821-2) (raw rule beats epoch methods; longer windows help). | supported | The van Hees paper gives SD under 3.0 mg on two of three axes in 30-minute blocks; 13 mg over 60 min is GGIR's default. The pulse veto and "two hours still with no pulse" are app heuristics: no published source. |
| Watch-side worn gate | The heart rate sensor stops 30 s after the platform's off-body sensor says "off", and runs again for 30 s on each wake-up (screen on, charger pulled) while the watch stays off the wrist (`WornGate`). | None. | app heuristic | The off-body sensor is the primary wear signal; this is a power choice on it, `OFF_DELAY_MILLIS` is not from a paper. The van Hees stillness rule belongs to the phone side. |
| Stillness through a window | Accelerometer spread per 5 s block above 0.3 m/s2 moves; window spoiled if over 20% of blocks move. | None. | app heuristic | The KDoc says "judgement, not fitted". |
| Gravity and angle features | Per-minute spread and angle from the raw signal. | van Hees et al., PLoS One 2013;8:e61691, [10.1371/journal.pone.0061691](https://doi.org/10.1371/journal.pone.0061691). | concept only | Thresholds are app heuristics. |

## 6. Cycle and temperature

| Feature | What the app does | Supporting source(s) | Strength | Note |
|---|---|---|---|---|
| Wrist skin temperature at night | A nightly baseline shift from the watch's skin-temperature sensor. | Kräuchi et al., Nature 1999;401:36, [10.1038/43366](https://doi.org/10.1038/43366) (distal skin warming and sleep onset). Raymann et al., Am J Physiol Regul Integr Comp Physiol 2005 (PMID 15677527; skin temperature changes sleep-onset latency). | concept only | These show skin temperature belongs to sleep physiology. They do not validate a wrist consumer sensor, a baseline shift, or any cycle-phase or illness inference. |
| Cycle phase and period estimate | Calendar and temperature based estimates in the cycle code. | None collected here. | not assessed | The cycle code keeps its own source list (`CycleSources` in health-calculations); this check did not review it or cycle prediction. |

## 7. Energy and zones

| Feature | What the app does | Supporting source(s) | Strength | Note |
|---|---|---|---|---|
| Maximum heart rate | 208 - 0.7 x age; a women's formula. | Tanaka et al., J Am Coll Cardiol 2001;37:153, [10.1016/s0735-1097(00)01054-8](https://doi.org/10.1016/s0735-1097(00)01054-8) (351 studies). Gulati et al., Circulation 2010;122:130, [10.1161/CIRCULATIONAHA.110.939249](https://doi.org/10.1161/CIRCULATIONAHA.110.939249) (206 - 0.88 x age, 5437 women). | supported | Gulati's cohort was women referred for treadmill testing, mostly around 52: weak for young women. A formula has a large per-person error. |
| Zones and intensity minutes | Heart-rate-reserve zones; vigorous minutes count double. | Garber et al., Med Sci Sports Exerc 2011;43:1334, [10.1249/MSS.0b013e318213fefb](https://doi.org/10.1249/MSS.0b013e318213fefb). Bull et al., Br J Sports Med 2020;54:1451, [10.1136/bjsports-2020-102955](https://doi.org/10.1136/bjsports-2020-102955). Swain & Leutholtz, Med Sci Sports Exerc 1997;29:410, [10.1097/00005768-199703000-00018](https://doi.org/10.1097/00005768-199703000-00018) (%HRR equals %VO2R). | supported | The KDoc's table numbers from Garber were not checked. |
| Cardio load | Banister TRIMP with the sex-specific constants. | Morton, Fitz-Clarke & Banister, J Appl Physiol 1990;69:1171, [10.1152/jappl.1990.69.3.1171](https://doi.org/10.1152/jappl.1990.69.3.1171). | supported | The constants as restated in the code were not checked against the paper. |
| Workout energy | MET table value; heart-rate equation for steady effort. | Herrmann et al., J Sport Health Sci 2024;13:6, [10.1016/j.jshs.2023.10.010](https://doi.org/10.1016/j.jshs.2023.10.010) (Compendium). Keytel et al., J Sports Sci 2005;23:289, [10.1080/02640410470001730089](https://doi.org/10.1080/02640410470001730089). Moore et al., Med Sci Sports Exerc 2021;53:165, [10.1249/MSS.0000000000002430](https://doi.org/10.1249/MSS.0000000000002430) (cadence-based walking METs). | concept only | MET values give population-average energy. The individual codes and values in the code were not checked against the Compendium. Keytel is for submaximal effort only. |
| Move reminder (watch) | Comes after 50 min without a walk, in the wearer's hours and weekdays (default every day 8 to 21). A walk is 30 steps in a minute or 40 over two, up to the moment of the check. After 30 intensity minutes today (a fifth of the week's 150) after 100 min. Says what the week from Monday lacks of 150, vigorous minutes counting double. Heart rate counts only with a known age or maximum | [Bull 2020](https://doi.org/10.1136/bjsports-2020-102955) (WHO: 150 to 300 moderate or 75 to 150 vigorous min a week; limit sedentary time) | App heuristic | The 50 min and default hours follow Samsung's inactivity alert; the doubling and the 30 min a day have no published source. Exercise does not cancel sitting, so the reminder comes less often, never not at all. Intensity minutes are health-calculations' `calculateIntensityMinutes`, over the watch's own heart rate and workouts |

## 8. Auto workouts and strength

| Feature | What the app does | Supporting source(s) | Strength | Note |
|---|---|---|---|---|
| Walk, run and ride detection | Step minutes (walk from 80 per min, run from 140), heart rate and wrist movement; 10 min to offer a walk, 8 for a run. | CAPTURE-24 (Chan et al., Sci Data 2024;11:1135, [10.1038/s41597-024-03960-3](https://doi.org/10.1038/s41597-024-03960-3)) is a free-living wrist dataset. Chase et al., Hum Mov Sci 2023, [10.1016/j.humov.2023.103117](https://doi.org/10.1016/j.humov.2023.103117) (cadence at the walk-run transition). | app heuristic | Datasets and a cadence paper, not the thresholds. The code says "judgement, not fitted". |
| Strength: repetition counting | Peaks in wrist acceleration. | Soro et al., Sensors 2019;19:714, [10.3390/s19030714](https://doi.org/10.3390/s19030714). Prabhu et al., Sensors 2020;20:4791, [10.3390/s20174791](https://doi.org/10.3390/s20174791). | concept only | Only the records were opened (reviews). |

## Not verified

Cited in code or reports but not opened in this check. Do not rely on them.

- Task Force of ESC/NASPE 1996, Circulation 93:1043 (PMID 8598068). The DOI 10.1161/01.CIR.93.5.1043 in the code was not seen.
- The training sets of the stage model: "DREAMT: Wang, Yang, Shetty & Dunn, PhysioNet 2.2.0" and "Wang 2024".
- Perez-Pozuelo et al., Sci Rep 2022, 10.1038/s41598-022-11792-7 (heart-rate sleep window): author list not confirmed.
- Brooks & Lack, Sleep 2006;29:831, 10.1093/sleep/29.6.831 (naps): cited in the library's KDoc for the 20 min nap length; not used here: the paper has not been read for this claim.
- Physiol Rep 2025, 10.14814/phy2.70527 (wearable night validation): title and authors not captured; the figures are not used above.
- Pecchia et al. 2018 (ultra-short HRV) and Castaldo et al. 2019 (ultra-short HRV for stress; the row above relies only on its record): no DOI captured; Castaldo 2015 meta-analysis not found.
- Karvonen 1957; ACSM "Table 1/4" numbers; the Banister constants in doi:10.2147/CIA.S211568.
- ISO 81060-3; McEvoy 2024 (ESC), Unger 2020 (ISH) and the 2025 AHA update DOIs; the individual category cut-offs of the BP guidelines.
- Willetts 2018 (activity recognition), Morris 2014 (RecoFit), Mukkamala 2023 and 2022 (Aurora project); the active-versus-passive recovery paper (Int J Sports Med 2021) and the VA study on 2-minute recovery.
- Wrist-temperature cycle or fever detection; ECG heart-rate thresholds (Pan & Tompkins 1985 is the QRS family only if the code follows it).
- Brodie 2008 (ski fusion capture): not found.

## Open validation

What is not yet checked, in one list:

- LIDS: compare stages with weight 0 and 0.3 on our own nights; until then it is not a validated component.
- Night and daytime HRV from 25 Hz wrist PPG against an ECG or chest strap.
- MeanNN of a daytime window as 60000 / mean heart rate of the window (not the mean of the intervals; small difference at rest, not quantified), and "moving" from steps records: neither is validated. Daytime stress from MeanNN and heart rate at rest: no reference for the score; the threshold and rest rule are app heuristics.
- Pulse-wave features and confidence: method from finger PPG, unvalidated on wrist PPG at 25 Hz.
- Cuff-calibrated BP: a feasibility screen only, no ESH validation.
- Naps: the 20 minute minimum and the thresholds have no source and no reference recording.
- Wear detection: the pulse veto and the two-hour stillness are app heuristics; no paper tests them.
- Sleep stages: sleep/wake and REM versus non-REM were evaluated offline against PSG-labelled nights (see `docs/features/watches.md`); four-class staging (light and deep) against polysomnography is not reported. Agreement with Samsung Health is the only stage comparison on our own nights.
- Night HRV window cap (`MAX_WINDOWS_PER_NIGHT`, 24): a battery choice, never measured against yield.

See also [wear-ppg-hrv.md](wear-ppg-hrv.md) for the raw-signal measurements behind the HRV rows.
