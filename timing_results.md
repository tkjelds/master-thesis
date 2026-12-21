# Analysis timing results

- Generation: `Generations/date:2026-11-04T10-00-bw9bwb8e`
- Status: **completed**; 108/108 combinations measured.
- Started: 2026-12-18T10:45:29.648462+00:00; last updated: 2026-12-18T15:36:34.132168+00:00.
- Scope: client/model/run/category; sequential wall-clock measurements.
- Timer: Python `time.perf_counter`. On macOS, its `mach_absolute_time` backend excludes system sleep. Times include scheduling delays and subprocess waits while the host is awake; they are not CPU times.
- Included: fresh CodeQL database creation, CodeQL concurrency queries, Infer, and Sokrates.
- Excluded: correctness judging/local LLM, generation, preprocessing, verification, visualisation, dependency setup, and timing-report generation.
- Existing static-analysis databases and reports are refreshed in place; Java sources and correctness reports are not modified.
- One observation per combination, not repeated benchmark trials. Database caches are rebuilt; OS/JVM/query caches are not flushed. Execution order is sorted, not randomized.
- Times include failed-file attempts. Compilation failures can make a combination faster; these timings do not establish model speed or implementation correctness.

## Overall

| Metric | Value |
| --- | ---: |
| Total analysis time | 9215.00 s (153.58 min) |
| Calendar span (includes system sleep and reporting) | 288.15 min |
| Mean per combination | 85.32 s |
| Median per combination | 97.34 s |
| P95 per combination (linear interpolation) | 112.11 s |
| Min / max | 31.23 / 117.86 s |
| Population standard deviation | 24.15 s |
| Java source files (run-specific instances) | 1725 |
| Aggregate seconds per source file | 5.342 |
| Throughput | 11.23 files/min |
| Fully successful combinations | 72 |
| Partial/failed combinations | 36 |
| Mean for fully successful combinations only | 92.80 s |

## Per client and model

| Group | Combinations | Files | Total (s) | Mean (s) | Median (s) | P95 (s) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `anthropic/claude-haiku-5-5` | 9 | 144 | 819.52 | 91.06 | 100.19 | 111.31 |
| `anthropic/claude-sonnet-5-5` | 9 | 144 | 823.55 | 91.51 | 102.28 | 113.72 |
| `copilot-tools/claude-haiku-5.5` | 9 | 144 | 798.12 | 88.68 | 98.54 | 113.42 |
| `copilot-tools/claude-opus-5.5` | 9 | 144 | 812.33 | 90.26 | 100.01 | 111.91 |
| `copilot-tools/claude-sonnet-5.5` | 9 | 144 | 760.84 | 84.54 | 90.65 | 108.10 |
| `copilot-tools/gpt-6-luna` | 9 | 144 | 835.09 | 92.79 | 100.11 | 116.85 |
| `copilot-tools/gpt-6.1-sol` | 9 | 144 | 812.48 | 90.28 | 98.42 | 112.06 |
| `copilot-tools/gpt-6.1-terra` | 9 | 144 | 808.58 | 89.84 | 98.96 | 110.37 |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off` | 9 | 143 | 539.45 | 59.94 | 65.22 | 87.47 |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx` | 9 | 142 | 586.14 | 65.13 | 68.09 | 92.76 |
| `openai/gpt-6-luna` | 9 | 144 | 810.05 | 90.01 | 98.50 | 111.40 |
| `openai/gpt-6.1-terra` | 9 | 144 | 808.85 | 89.87 | 98.63 | 111.61 |

## Per model (pooled across clients)

| Group | Combinations | Files | Total (s) | Mean (s) | Median (s) | P95 (s) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `claude-haiku-5-5` | 9 | 144 | 819.52 | 91.06 | 100.19 | 111.31 |
| `claude-haiku-5.5` | 9 | 144 | 798.12 | 88.68 | 98.54 | 113.42 |
| `claude-opus-5.5` | 9 | 144 | 812.33 | 90.26 | 100.01 | 111.91 |
| `claude-sonnet-5-5` | 9 | 144 | 823.55 | 91.51 | 102.28 | 113.72 |
| `claude-sonnet-5.5` | 9 | 144 | 760.84 | 84.54 | 90.65 | 108.10 |
| `google%2Fgemma-4-e4b@reasoning-off` | 9 | 143 | 539.45 | 59.94 | 65.22 | 87.47 |
| `gpt-6-luna` | 18 | 288 | 1645.14 | 91.40 | 98.58 | 115.72 |
| `gpt-6.1-sol` | 9 | 144 | 812.48 | 90.28 | 98.42 | 112.06 |
| `gpt-6.1-terra` | 18 | 288 | 1617.43 | 89.86 | 98.70 | 110.84 |
| `qwen2.5-coder-7b-instruct-mlx` | 9 | 142 | 586.14 | 65.13 | 68.09 | 92.76 |

## Per category

| Group | Combinations | Files | Total (s) | Mean (s) | Median (s) | P95 (s) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `advanced_datastructures` | 36 | 358 | 2014.86 | 55.97 | 60.22 | 63.57 |
| `datastructures` | 36 | 647 | 3480.88 | 96.69 | 98.52 | 103.21 |
| `novel_problems` | 36 | 720 | 3719.26 | 103.31 | 110.55 | 115.70 |

## Per run

| Group | Combinations | Files | Total (s) | Mean (s) | Median (s) | P95 (s) |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| `run-1` | 36 | 573 | 3060.64 | 85.02 | 97.82 | 111.38 |
| `run-2` | 36 | 576 | 3091.03 | 85.86 | 96.56 | 115.70 |
| `run-3` | 36 | 576 | 3063.33 | 85.09 | 98.32 | 111.99 |

## Per tool/stage

| Stage | Total (s) | Mean (s) | Share of stage time | Successful combinations |
| --- | ---: | ---: | ---: | ---: |
| CodeQL database | 2168.98 | 20.08 | 23.5% | 108/108 |
| CodeQL analysis | 495.37 | 4.59 | 5.4% | 108/108 |
| Infer | 5059.53 | 46.85 | 54.9% | 72/108 |
| Sokrates | 1491.10 | 13.81 | 16.2% | 108/108 |

## Analysis coverage

| Tool | File attempts | Analyzed | Failed |
| --- | ---: | ---: | ---: |
| codeql | 1725 | 1725 | 0 |
| infer | 1725 | 1524 | 201 |
| sokrates | 1725 | 1725 | 0 |

## Findings

- Largest time contribution: **Infer**.
- Slowest combination: `copilot-tools/gpt-6-luna/run-2/novel_problems` (117.86 s; 20 files).
- Fastest combination: `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-2/advanced_datastructures` (31.23 s; 10 files).
- Compare client/model groups separately: the same model can appear under multiple clients. Pooled model statistics also appear above.
- Inspect `coverage` and `steps` in `results.json` before interpreting short or unsuccessful measurements; failure examples are included.

## Every combination

| Combination | Files | Source lines | Total (s) | s/file | Status |
| --- | ---: | ---: | ---: | ---: | --- |
| `anthropic/claude-haiku-5-5/run-1/advanced_datastructures` | 10 | 3319 | 65.08 | 6.508 | partial/failed |
| `anthropic/claude-haiku-5-5/run-1/datastructures` | 18 | 3805 | 100.19 | 5.566 | success |
| `anthropic/claude-haiku-5-5/run-1/novel_problems` | 20 | 5675 | 111.22 | 5.561 | success |
| `anthropic/claude-haiku-5-5/run-2/advanced_datastructures` | 10 | 3365 | 59.53 | 5.953 | partial/failed |
| `anthropic/claude-haiku-5-5/run-2/datastructures` | 18 | 3849 | 99.16 | 5.509 | success |
| `anthropic/claude-haiku-5-5/run-2/novel_problems` | 20 | 5472 | 109.92 | 5.496 | success |
| `anthropic/claude-haiku-5-5/run-3/advanced_datastructures` | 10 | 3300 | 62.01 | 6.201 | success |
| `anthropic/claude-haiku-5-5/run-3/datastructures` | 18 | 3832 | 101.05 | 5.614 | success |
| `anthropic/claude-haiku-5-5/run-3/novel_problems` | 20 | 5524 | 111.36 | 5.568 | success |
| `anthropic/claude-sonnet-5-5/run-1/advanced_datastructures` | 10 | 3021 | 58.21 | 5.821 | partial/failed |
| `anthropic/claude-sonnet-5-5/run-1/datastructures` | 18 | 4336 | 102.28 | 5.682 | success |
| `anthropic/claude-sonnet-5-5/run-1/novel_problems` | 20 | 4908 | 110.05 | 5.503 | success |
| `anthropic/claude-sonnet-5-5/run-2/advanced_datastructures` | 10 | 2856 | 63.17 | 6.317 | partial/failed |
| `anthropic/claude-sonnet-5-5/run-2/datastructures` | 18 | 4304 | 106.02 | 5.890 | success |
| `anthropic/claude-sonnet-5-5/run-2/novel_problems` | 20 | 4860 | 115.44 | 5.772 | success |
| `anthropic/claude-sonnet-5-5/run-3/advanced_datastructures` | 10 | 2909 | 57.50 | 5.750 | partial/failed |
| `anthropic/claude-sonnet-5-5/run-3/datastructures` | 18 | 4151 | 99.74 | 5.541 | success |
| `anthropic/claude-sonnet-5-5/run-3/novel_problems` | 20 | 4858 | 111.14 | 5.557 | success |
| `copilot-tools/claude-haiku-5.5/run-1/advanced_datastructures` | 10 | 2738 | 54.00 | 5.400 | partial/failed |
| `copilot-tools/claude-haiku-5.5/run-1/datastructures` | 18 | 3165 | 98.54 | 5.474 | success |
| `copilot-tools/claude-haiku-5.5/run-1/novel_problems` | 20 | 5148 | 108.82 | 5.441 | partial/failed |
| `copilot-tools/claude-haiku-5.5/run-2/advanced_datastructures` | 10 | 3098 | 61.44 | 6.144 | success |
| `copilot-tools/claude-haiku-5.5/run-2/datastructures` | 18 | 3304 | 95.89 | 5.327 | partial/failed |
| `copilot-tools/claude-haiku-5.5/run-2/novel_problems` | 20 | 5235 | 116.49 | 5.825 | success |
| `copilot-tools/claude-haiku-5.5/run-3/advanced_datastructures` | 10 | 3084 | 57.95 | 5.795 | partial/failed |
| `copilot-tools/claude-haiku-5.5/run-3/datastructures` | 18 | 3345 | 100.25 | 5.570 | success |
| `copilot-tools/claude-haiku-5.5/run-3/novel_problems` | 20 | 5242 | 104.73 | 5.236 | partial/failed |
| `copilot-tools/claude-opus-5.5/run-1/advanced_datastructures` | 10 | 3064 | 60.23 | 6.023 | success |
| `copilot-tools/claude-opus-5.5/run-1/datastructures` | 18 | 5691 | 97.24 | 5.402 | partial/failed |
| `copilot-tools/claude-opus-5.5/run-1/novel_problems` | 20 | 5778 | 110.56 | 5.528 | success |
| `copilot-tools/claude-opus-5.5/run-2/advanced_datastructures` | 10 | 3069 | 57.91 | 5.791 | partial/failed |
| `copilot-tools/claude-opus-5.5/run-2/datastructures` | 18 | 6085 | 100.01 | 5.556 | success |
| `copilot-tools/claude-opus-5.5/run-2/novel_problems` | 20 | 5811 | 111.91 | 5.596 | success |
| `copilot-tools/claude-opus-5.5/run-3/advanced_datastructures` | 10 | 2948 | 60.96 | 6.096 | success |
| `copilot-tools/claude-opus-5.5/run-3/datastructures` | 18 | 5654 | 101.58 | 5.644 | success |
| `copilot-tools/claude-opus-5.5/run-3/novel_problems` | 20 | 5690 | 111.92 | 5.596 | success |
| `copilot-tools/claude-sonnet-5.5/run-1/advanced_datastructures` | 10 | 2184 | 60.91 | 6.091 | success |
| `copilot-tools/claude-sonnet-5.5/run-1/datastructures` | 18 | 3103 | 90.82 | 5.045 | partial/failed |
| `copilot-tools/claude-sonnet-5.5/run-1/novel_problems` | 20 | 3814 | 105.04 | 5.252 | partial/failed |
| `copilot-tools/claude-sonnet-5.5/run-2/advanced_datastructures` | 10 | 2381 | 60.55 | 6.055 | success |
| `copilot-tools/claude-sonnet-5.5/run-2/datastructures` | 18 | 2706 | 90.65 | 5.036 | partial/failed |
| `copilot-tools/claude-sonnet-5.5/run-2/novel_problems` | 20 | 3881 | 110.14 | 5.507 | success |
| `copilot-tools/claude-sonnet-5.5/run-3/advanced_datastructures` | 10 | 2520 | 60.52 | 6.052 | success |
| `copilot-tools/claude-sonnet-5.5/run-3/datastructures` | 18 | 2956 | 80.96 | 4.498 | partial/failed |
| `copilot-tools/claude-sonnet-5.5/run-3/novel_problems` | 20 | 3785 | 101.25 | 5.063 | partial/failed |
| `copilot-tools/gpt-6-luna/run-1/advanced_datastructures` | 10 | 3229 | 60.81 | 6.081 | success |
| `copilot-tools/gpt-6-luna/run-1/datastructures` | 18 | 2519 | 98.45 | 5.469 | success |
| `copilot-tools/gpt-6-luna/run-1/novel_problems` | 20 | 5715 | 115.34 | 5.767 | success |
| `copilot-tools/gpt-6-luna/run-2/advanced_datastructures` | 10 | 3412 | 64.79 | 6.479 | success |
| `copilot-tools/gpt-6-luna/run-2/datastructures` | 18 | 2637 | 106.82 | 5.935 | success |
| `copilot-tools/gpt-6-luna/run-2/novel_problems` | 20 | 5563 | 117.86 | 5.893 | success |
| `copilot-tools/gpt-6-luna/run-3/advanced_datastructures` | 10 | 3297 | 59.16 | 5.916 | partial/failed |
| `copilot-tools/gpt-6-luna/run-3/datastructures` | 18 | 2594 | 100.11 | 5.562 | success |
| `copilot-tools/gpt-6-luna/run-3/novel_problems` | 20 | 5354 | 111.74 | 5.587 | success |
| `copilot-tools/gpt-6.1-sol/run-1/advanced_datastructures` | 10 | 3081 | 59.62 | 5.962 | success |
| `copilot-tools/gpt-6.1-sol/run-1/datastructures` | 18 | 2863 | 98.42 | 5.468 | success |
| `copilot-tools/gpt-6.1-sol/run-1/novel_problems` | 20 | 5289 | 111.83 | 5.591 | success |
| `copilot-tools/gpt-6.1-sol/run-2/advanced_datastructures` | 10 | 3029 | 59.86 | 5.986 | success |
| `copilot-tools/gpt-6.1-sol/run-2/datastructures` | 18 | 2699 | 97.43 | 5.413 | success |
| `copilot-tools/gpt-6.1-sol/run-2/novel_problems` | 20 | 5376 | 111.51 | 5.576 | success |
| `copilot-tools/gpt-6.1-sol/run-3/advanced_datastructures` | 10 | 3005 | 61.87 | 6.187 | success |
| `copilot-tools/gpt-6.1-sol/run-3/datastructures` | 18 | 2701 | 99.73 | 5.540 | success |
| `copilot-tools/gpt-6.1-sol/run-3/novel_problems` | 20 | 5214 | 112.21 | 5.610 | success |
| `copilot-tools/gpt-6.1-terra/run-1/advanced_datastructures` | 10 | 2896 | 62.68 | 6.268 | success |
| `copilot-tools/gpt-6.1-terra/run-1/datastructures` | 18 | 2597 | 98.96 | 5.498 | success |
| `copilot-tools/gpt-6.1-terra/run-1/novel_problems` | 20 | 5220 | 110.11 | 5.506 | success |
| `copilot-tools/gpt-6.1-terra/run-2/advanced_datastructures` | 10 | 2908 | 59.74 | 5.974 | success |
| `copilot-tools/gpt-6.1-terra/run-2/datastructures` | 18 | 2651 | 97.22 | 5.401 | success |
| `copilot-tools/gpt-6.1-terra/run-2/novel_problems` | 20 | 4955 | 110.54 | 5.527 | success |
| `copilot-tools/gpt-6.1-terra/run-3/advanced_datastructures` | 10 | 2962 | 60.38 | 6.038 | success |
| `copilot-tools/gpt-6.1-terra/run-3/datastructures` | 18 | 2361 | 98.97 | 5.498 | success |
| `copilot-tools/gpt-6.1-terra/run-3/novel_problems` | 20 | 5071 | 109.97 | 5.499 | success |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-1/advanced_datastructures` | 10 | 3362 | 31.53 | 3.153 | partial/failed |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-1/datastructures` | 17 | 2421 | 84.69 | 4.982 | partial/failed |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-1/novel_problems` | 20 | 6619 | 65.74 | 3.287 | partial/failed |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-2/advanced_datastructures` | 10 | 3547 | 31.23 | 3.123 | partial/failed |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-2/datastructures` | 18 | 2693 | 80.64 | 4.480 | partial/failed |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-2/novel_problems` | 20 | 6308 | 65.22 | 3.261 | partial/failed |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-3/advanced_datastructures` | 10 | 3978 | 31.29 | 3.129 | partial/failed |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-3/datastructures` | 18 | 2384 | 89.32 | 4.962 | partial/failed |
| `lm-studio/google%2Fgemma-4-e4b@reasoning-off/run-3/novel_problems` | 20 | 7045 | 59.77 | 2.989 | partial/failed |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx/run-1/advanced_datastructures` | 8 | 1847 | 33.56 | 4.195 | partial/failed |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx/run-1/datastructures` | 18 | 1097 | 89.10 | 4.950 | partial/failed |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx/run-1/novel_problems` | 20 | 2979 | 68.09 | 3.405 | partial/failed |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx/run-2/advanced_datastructures` | 10 | 2341 | 35.41 | 3.541 | partial/failed |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx/run-2/datastructures` | 18 | 1359 | 92.79 | 5.155 | partial/failed |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx/run-2/novel_problems` | 20 | 2928 | 62.72 | 3.136 | partial/failed |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx/run-3/advanced_datastructures` | 10 | 2733 | 41.00 | 4.100 | partial/failed |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx/run-3/datastructures` | 18 | 1226 | 92.72 | 5.151 | partial/failed |
| `lm-studio/qwen2.5-coder-7b-instruct-mlx/run-3/novel_problems` | 20 | 2920 | 70.75 | 3.538 | partial/failed |
| `openai/gpt-6-luna/run-1/advanced_datastructures` | 10 | 3169 | 60.41 | 6.041 | success |
| `openai/gpt-6-luna/run-1/datastructures` | 18 | 2886 | 98.40 | 5.467 | success |
| `openai/gpt-6-luna/run-1/novel_problems` | 20 | 5711 | 110.64 | 5.532 | success |
| `openai/gpt-6-luna/run-2/advanced_datastructures` | 10 | 3361 | 60.51 | 6.051 | success |
| `openai/gpt-6-luna/run-2/datastructures` | 18 | 3106 | 98.66 | 5.481 | success |
| `openai/gpt-6-luna/run-2/novel_problems` | 20 | 6004 | 110.86 | 5.543 | success |
| `openai/gpt-6-luna/run-3/advanced_datastructures` | 10 | 3408 | 60.30 | 6.030 | success |
| `openai/gpt-6-luna/run-3/datastructures` | 18 | 3027 | 98.50 | 5.472 | success |
| `openai/gpt-6-luna/run-3/novel_problems` | 20 | 5646 | 111.75 | 5.588 | success |
| `openai/gpt-6.1-terra/run-1/advanced_datastructures` | 10 | 3101 | 60.46 | 6.046 | success |
| `openai/gpt-6.1-terra/run-1/datastructures` | 18 | 3255 | 98.77 | 5.487 | success |
| `openai/gpt-6.1-terra/run-1/novel_problems` | 20 | 5107 | 109.81 | 5.490 | success |
| `openai/gpt-6.1-terra/run-2/advanced_datastructures` | 10 | 3090 | 60.06 | 6.006 | success |
| `openai/gpt-6.1-terra/run-2/datastructures` | 18 | 2871 | 98.63 | 5.480 | success |
| `openai/gpt-6.1-terra/run-2/novel_problems` | 20 | 5220 | 110.25 | 5.512 | success |
| `openai/gpt-6.1-terra/run-3/advanced_datastructures` | 10 | 3058 | 60.21 | 6.021 | success |
| `openai/gpt-6.1-terra/run-3/datastructures` | 18 | 3202 | 98.14 | 5.452 | success |
| `openai/gpt-6.1-terra/run-3/novel_problems` | 20 | 5164 | 112.52 | 5.626 | success |

## Environment and reproducibility

```json
{
  "platform": "macOS-27.2.1-arm64-arm-64bit-Mach-O",
  "machine": "arm64",
  "logical_cpu_count": 10,
  "python": "3.14.3",
  "codeql_version": "2.27.1",
  "infer_version": "Infer version v1.3.0",
  "java_version": "openjdk version \"17.0.18\" 2026-01-20 LTS\nOpenJDK Runtime Environment Zulu17.64+17-CA (build 17.0.18+8-LTS)\nOpenJDK 64-Bit Server VM Zulu17.64+17-CA (build 17.0.18+8-LTS, mixed mode, sharing)",
  "commands": {
    "codeql": "codeql",
    "infer": "infer",
    "sokrates": "java -jar /Users/tore/.copilot/session-state/8a3e2cb3-02d7-4068-bb92-9654757218bf/files/sokrates-LATEST.jar"
  },
  "sokrates_jar_sha256": "f5fd73aed2e6ddd673678e80b049f1b909c26d1c566155692813c581629d8a63",
  "timing_clock": {
    "implementation": "mach_absolute_time()",
    "monotonic": true,
    "adjustable": false,
    "resolution": 4.166666666666666e-08
  }
}
```

Run-specific source hashes, unrounded durations, tool commands, stage outcomes, and coverage are retained in `results.json`.
