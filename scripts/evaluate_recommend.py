#!/usr/bin/env python3
"""Offline structural evaluation for the Little Blue Note recommender.

This dataset has no historical click labels, so this script deliberately reports
coverage, personalization, diversity, self-recommendation rate, and model-integrity
metrics instead of pretending that precision/recall can be measured without truth.
"""

from __future__ import annotations

import argparse
import json
import math
import os
import statistics
from itertools import combinations


ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


def load_json(path):
    with open(path, encoding="utf-8") as handle:
        return json.load(handle)


def affinity(model, user_id):
    weights = model["weights"]
    components = model["users"].get(str(user_id), {})
    scores = {}
    for key, weight_key in (
        ("struct", "alpha_struct"),
        ("sem", "beta_semantic"),
        ("cross", "gamma_cross"),
    ):
        weight = float(weights[weight_key])
        for target, score in components.get(key, []):
            scores[target] = scores.get(target, 0.0) + weight * float(score)
    return scores


def ranked_feed(model, users_by_id, posts, user_id, top_k):
    scores = affinity(model, user_id)
    interests = set(users_by_id[user_id].get("interests") or [])
    max_post_id = max(post["id"] for post in posts)
    ranked = []
    for post in posts:
        author = post["authorId"]
        score = scores.get(author, 0.0)
        if post.get("field") in interests:
            score += 0.18
        score += min(0.12, post["id"] / (max_post_id + 1) * 0.12)
        if author == user_id:
            score -= 0.5
        ranked.append((score, post))
    ranked.sort(key=lambda item: (-item[0], -item[1]["id"]))
    return [post for _, post in ranked[:top_k]]


def evaluate(model, users, posts, top_k):
    users_by_id = {int(user["id"]): user for user in users}
    model_users = sorted(int(user_id) for user_id in model["users"])
    valid_users = set(users_by_id)
    weights = model["weights"]
    weight_sum = sum(float(weights[key]) for key in ("alpha_struct", "beta_semantic", "gamma_cross"))

    signal_total = 0
    valid_signal_total = 0
    nonempty = {"struct": 0, "sem": 0, "cross": 0}
    for user_id in model_users:
        components = model["users"][str(user_id)]
        for component in nonempty:
            signals = components.get(component, [])
            if signals:
                nonempty[component] += 1
            for target, score in signals:
                signal_total += 1
                if (
                    int(target) in valid_users
                    and int(target) != user_id
                    and math.isfinite(float(score))
                    and float(score) >= 0
                ):
                    valid_signal_total += 1

    feeds = {user_id: ranked_feed(model, users_by_id, posts, user_id, top_k) for user_id in model_users}
    recommended_posts = {post["id"] for feed in feeds.values() for post in feed}
    recommended_authors = {post["authorId"] for feed in feeds.values() for post in feed}
    unique_fields = [len({post.get("field") for post in feed}) for feed in feeds.values()]
    self_rates = [
        sum(post["authorId"] == user_id for post in feed) / max(len(feed), 1)
        for user_id, feed in feeds.items()
    ]

    sample_ids = model_users[: min(30, len(model_users))]
    dissimilarities = []
    for first, second in combinations(sample_ids, 2):
        left = {post["id"] for post in feeds[first]}
        right = {post["id"] for post in feeds[second]}
        union = left | right
        dissimilarities.append(1 - len(left & right) / max(len(union), 1))

    metrics = {
        "users": len(users),
        "posts": len(posts),
        "model_users": len(model_users),
        "top_k": top_k,
        "weight_sum": round(weight_sum, 9),
        "model_user_coverage": round(len(set(model_users) & valid_users) / max(len(valid_users), 1), 6),
        "valid_signal_rate": round(valid_signal_total / max(signal_total, 1), 6),
        "component_user_coverage": {
            key: round(value / max(len(model_users), 1), 6) for key, value in nonempty.items()
        },
        "catalog_post_coverage_at_k": round(len(recommended_posts) / max(len(posts), 1), 6),
        "catalog_author_coverage_at_k": round(len(recommended_authors) / max(len(users), 1), 6),
        "average_unique_fields_at_k": round(statistics.fmean(unique_fields), 4),
        "average_pairwise_personalization": round(
            statistics.fmean(dissimilarities) if dissimilarities else 0.0, 6
        ),
        "self_authored_recommendation_rate": round(statistics.fmean(self_rates), 6),
    }
    checks = {
        "weights_sum_to_one": abs(weight_sum - 1.0) <= 1.0e-6,
        "model_covers_seeded_users": metrics["model_user_coverage"] >= 0.95,
        "signals_reference_valid_users": metrics["valid_signal_rate"] == 1.0,
        "recommendations_are_personalized": metrics["average_pairwise_personalization"] >= 0.10,
        "recommendations_have_field_diversity": metrics["average_unique_fields_at_k"] >= 2.0,
        "own_posts_are_suppressed": metrics["self_authored_recommendation_rate"] <= 0.05,
    }
    return {"metrics": metrics, "checks": checks, "passed": all(checks.values())}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--model",
        default=os.path.join(ROOT, "backend", "lbn-recommend-service", "src", "main", "resources", "recommend_model.json"),
    )
    parser.add_argument("--users", default=os.path.join(ROOT, "data", "generated", "users.json"))
    parser.add_argument("--posts", default=os.path.join(ROOT, "data", "generated", "posts.json"))
    parser.add_argument("--top-k", type=int, default=20)
    parser.add_argument("--output")
    parser.add_argument("--no-strict", action="store_true", help="Always exit zero, even when a quality check fails")
    args = parser.parse_args()

    result = evaluate(
        load_json(args.model),
        load_json(args.users),
        load_json(args.posts),
        max(1, args.top_k),
    )
    rendered = json.dumps(result, ensure_ascii=False, indent=2)
    print(rendered)
    if args.output:
        with open(args.output, "w", encoding="utf-8") as handle:
            handle.write(rendered + "\n")
    if not args.no_strict and not result["passed"]:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
