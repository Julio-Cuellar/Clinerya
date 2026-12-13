"""Small in-process metrics registry; exposes no request or patient data."""

from collections import Counter
from threading import Lock
from time import perf_counter


_lock = Lock()
_evaluations: Counter[tuple[str, str]] = Counter()
_errors: Counter[str] = Counter()
_latency_count = 0
_latency_sum = 0.0
_latency_buckets = {bound: 0 for bound in (0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 0.8, 1.0, 2.5, 5.0)}
_dlq_total = 0


def record_evaluation(stage: str, decision: str) -> None:
    with _lock:
        _evaluations[(stage, decision)] += 1


def record_error(kind: str) -> None:
    with _lock:
        _errors[kind] += 1


def record_dlq() -> None:
    global _dlq_total
    with _lock:
        _dlq_total += 1


def record_pre_qr_latency(seconds: float) -> None:
    global _latency_count, _latency_sum
    with _lock:
        _latency_count += 1
        _latency_sum += seconds
        for bound in _latency_buckets:
            if seconds <= bound:
                _latency_buckets[bound] += 1


def render_prometheus() -> str:
    with _lock:
        lines = [
            "# HELP antifraud_evaluations_total Completed evaluations by stage and decision.",
            "# TYPE antifraud_evaluations_total counter",
        ]
        for (stage, decision), count in sorted(_evaluations.items()):
            lines.append(f'antifraud_evaluations_total{{stage="{stage}",decision="{decision}"}} {count}')
        lines.extend([
            "# HELP antifraud_pre_qr_latency_seconds PRE_QR evaluation latency.",
            "# TYPE antifraud_pre_qr_latency_seconds histogram",
        ])
        for bound, count in _latency_buckets.items():
            lines.append(f'antifraud_pre_qr_latency_seconds_bucket{{le="{bound:g}"}} {count}')
        lines.extend([
            f"antifraud_pre_qr_latency_seconds_bucket{{le=\"+Inf\"}} {_latency_count}",
            f"antifraud_pre_qr_latency_seconds_count {_latency_count}",
            f"antifraud_pre_qr_latency_seconds_sum {_latency_sum:.9f}",
            "# HELP antifraud_dlq_total Deliveries rejected to the broker DLQ.",
            "# TYPE antifraud_dlq_total counter",
            f"antifraud_dlq_total {_dlq_total}",
            "# HELP antifraud_errors_total Worker and API errors by safe category.",
            "# TYPE antifraud_errors_total counter",
        ])
        for kind, count in sorted(_errors.items()):
            lines.append(f'antifraud_errors_total{{kind="{kind}"}} {count}')
        return "\n".join(lines) + "\n"


def start_timer() -> float:
    return perf_counter()


def elapsed(started: float) -> float:
    return perf_counter() - started
