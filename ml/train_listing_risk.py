"""
Offline training and ONNX export for CareerDB F12 Listing Risk Classifier.

Supports:
  1. Optional public EMSCAD-schema CSV (--dataset-csv path/to/fake_job_postings.csv)
     when available under verified licence.
  2. Built-in reproducible benchmark dataset + separate Indian-market test sample
     for deterministic CI/local build and evaluation.

Outputs:
  - backend/src/main/resources/models/listing_risk_v1.onnx
  - stdout JSON metrics for docs/evaluation.md
"""

from __future__ import annotations

import argparse
import csv
import json
from pathlib import Path
import random

import numpy as np
import onnxruntime as ort
from skl2onnx import convert_sklearn
from skl2onnx.common.data_types import StringTensorType
from sklearn.feature_extraction.text import TfidfVectorizer
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import average_precision_score, precision_recall_curve, f1_score
from sklearn.model_selection import train_test_split
from sklearn.pipeline import Pipeline


def build_benchmark_corpus(seed: int = 42) -> tuple[list[str], list[int]]:
    rng = random.Random(seed)
    legit_templates = [
        "Software Engineer Backend at {co}. Build distributed REST APIs in Java 21, Spring Boot, and PostgreSQL. 2-4 years experience. Apply on our careers portal careers.{dom}.",
        "Data Analyst role in Bengaluru. Work with SQL, Python, dbt, and product metrics dashboards. Full-time hybrid role with standard benefits. Recruiter contact: talent@{dom}.",
        "Frontend Engineer (React, TypeScript). Own design systems, query state with React Query, and accessibility audits. Interview rounds: coding, architecture, team fit.",
        "Platform SRE Intern (6 months). Stipend INR 35,000/month. Learn Kubernetes, Terraform, Prometheus, and Linux troubleshooting. Apply via official careers page.",
        "Product Manager - Payments. Collaborate with engineering and risk teams on UPI checkout conversion and merchant onboarding. Send resume through ATS link.",
        "Associate Consultant - Cloud Migration. Work with enterprise clients on AWS, IAM policies, and CI/CD pipelines. Structured 3-round interview process.",
        "Junior QA Automation Engineer. Write Playwright end-to-end tests and API contract suites in Java/TypeScript. No registration fee required.",
        "ML Engineer (NLP & Search). Fine-tune embeddings, evaluate recall@k and MRR on internal search benchmarks. Standard background check post offer.",
        "Technical Support Specialist - Night Shift. Assist B2B SaaS customers via Zendesk tickets and SQL log analysis. Fixed salary + shift allowance.",
        "Graduate Engineer Trainee 2026 batch. Campus hiring drive for CS/IT graduates. Online aptitude test followed by two technical interviews.",
    ]
    risky_templates = [
        "Urgent hiring {co}!! Earn Rs 5,000 to 12,000 daily working from home on mobile. Pay refundable registration fee of Rs 1,499 today to activate ID. Message on WhatsApp {wa} immediately.",
        "Direct joining Data Entry / Form Filling work without interview. Guaranteed income 45,000 weekly. Deposit Rs 2,500 security kit charge via UPI. Contact HR at {freemail}.",
        "Congratulations! Your resume shortlisted for {co} Back Office. Limited slots closing in 2 hours. Send Aadhaar, PAN card, bank passbook photo and Rs 999 verification fee to {tg}.",
        "Work from home Amazon/Flipkart parcel packing job! Earn 60,000/month Part Time. No experience needed. Pay Rs 1,999 ID card & uniform charge on PhonePe. WhatsApp only {wa}.",
        "Immediate MNC placement guarantee in IT company! Training + 100% job offer letter after paying Rs 15,000 onboarding deposit. Contact hr.recruitment.india@{freemail}.",
        "High paying Crypto / Trading Assistant remote job. $400/day guaranteed. Must pay refundable software license deposit before first payout. Message Telegram {tg}.",
        "Urgent Airport Ground Staff / Airline Ticketing Vacancy. 12th pass apply. Salary 48,000 + free flight. Pay processing charge Rs 3,200 today. Call or WhatsApp {wa}.",
        "Paid internship cum guaranteed PPO at {co}. Mandatory Rs 4,500 certification & laptop deposit fee before interview scheduling. Email {freemail}.",
        "Part time YouTube/Google review task job. Earn Rs 3,000 per hour liking videos! Join Telegram channel {tg} and deposit initial task unlock amount.",
        "Official {co} HR offering direct offer letter without technical round. Submit bank account details, OTP verification, and Rs 1,800 documentation fee to {freemail}.",
    ]

    companies = ["Acme Cloud", "FinBridge", "NovaGrid", "Orbital Systems", "MetroPay", "KiteWorks", "VerveTech", "PeakData"]
    domains = ["acmecloud.io", "finbridge.in", "novagrid.com", "orbitalsys.dev", "metropay.in", "kiteworks.com"]
    freemai_domains = ["gmail.com", "yahoo.com", "outlook.com", "hotmail.com"]
    telegrams = ["t.me/hr_fast_join", "@quick_hiring_desk", "t.me/wfh_tasks_in", "@placement_alert_24x7"]
    was = ["+91-98000-11223", "wa.me/919800011223", "+91-97111-22334"]

    texts: list[str] = []
    labels: list[int] = []

    for i in range(180):
        co = rng.choice(companies)
        dom = rng.choice(domains)
        t = rng.choice(legit_templates).format(co=co, dom=dom)
        if i % 5 == 0:
            t += " Compensation discussed during final HR round; direct ATS submission only."
        texts.append(t)
        labels.append(0)

    for i in range(160):
        co = rng.choice(companies)
        freemail = f"recruiter{i % 9}@{rng.choice(freemai_domains)}"
        t = rng.choice(risky_templates).format(
            co=co,
            freemail=freemail,
            tg=rng.choice(telegrams),
            wa=rng.choice(was),
        )
        texts.append(t)
        labels.append(1)

    # Hard edge cases (legit posts mentioning salary/stipend or startup Gmail, and subtle fee scams)
    hard_examples = [
        ("Founding Engineer at early-stage 4-person stealth startup. Equity + INR 18 LPA. Write directly to founders@stealthlabs.in or temporarily founders.stealth@gmail.com with GitHub links. No fees.", 0),
        ("Campus Internship Drive: Stipend Rs 15,000/month for 3 months in Pune. 2 coding rounds + 1 HR interview. Apply via university placement cell.", 0),
        ("Urgent freelance survey & typing project. Earn from home easily. Small refundable portal setup charge applies after registration. Contact via Telegram for slot.", 1),
        ("HR Executive required for reputed MNC client. Salary 35k. Candidates must transfer refundable caution deposit for interview gate pass.", 1),
        ("Remote Customer Success Associate. Standard contract, MacBook shipped by company IT post joining at zero cost to employee.", 0),
        ("Guaranteed Data Scientist job within 15 days! Register now with refundable documentation fee and send PAN copy on WhatsApp.", 1),
    ]
    for text, label in hard_examples * 4:
        texts.append(text)
        labels.append(label)

    return texts, labels


def build_indian_eval_sample() -> tuple[list[str], list[int]]:
    """Separate hand-labelled Indian job-posting evaluation slice (never used in training)."""
    samples = [
        ("Backend Developer (Java/Spring Boot) at Bengaluru fintech. 1-3 yrs exp, CTC 14-20 LPA. Apply via official Greenhouse link; recruiter uses @company.in email.", 0),
        ("Summer Intern - Web Development (Remote, India). Stipend INR 12,000/month. Task assignment + 30 min technical call. Apply on Internshala / company site.", 0),
        ("Graduate Software Trainee - Noida. 3-stage test + technical interview. No charges or deposits at any stage of hiring.", 0),
        ("Campus Placement Support - Infosys/TCS prep & direct job guarantee! Pay Rs 2,999 registration + offer letter verification fee on UPI. WhatsApp +91-98xxxxxx10.", 1),
        ("Part-time work from home Flipkart product rating & task job. Earn Rs 2,500–8,000 per day. Join Telegram @flipkart_task_pay and deposit Rs 1,000 starter fee.", 1),
        ("Urgent IndiGo Ground Staff / Cabin Crew Direct Bharti. 12th pass. Salary Rs 42,000. Pay Rs 2,150 uniform & gate-pass fee today to HR Gmail.", 1),
        ("Data Entry Home Job without investment? Wait: small Rs 750 KYC verification deposit required before releasing first payout. Send Aadhaar + PAN on WhatsApp.", 1),
        ("Junior QA Engineer - Hyderabad. Hybrid 3 days/week. Manual + Selenium testing. Submit resume through careers portal; interview invite sent from hr@kinetixsoft.in.", 0),
        ("Full Stack Intern - Early stage SaaS startup, Mumbai. Stipend Rs 18,000/month. Reach out to careers@mumbaiops.io with portfolio.", 0),
        ("Immediate Joining Back Office MNC! No interview needed. Send Aadhaar front/back, bank account number, and Rs 1,500 security fee via GPay to unlock offer.", 1),
        ("Operations Associate - Quick commerce dark store, Delhi NCR. Salary Rs 22,000/month + PF. Walk-in interview at regional hub; zero fees.", 0),
        ("Work from home mobile ad-clicking job! Guaranteed Rs 40,000/month. Limited slots today only—message Telegram @easy_income_in and pay Rs 999 ID fee.", 1),
    ]
    return [s[0] for s in samples], [s[1] for s in samples]


def load_emscad_csv(csv_path: Path) -> tuple[list[str], list[int]]:
    texts: list[str] = []
    labels: list[int] = []
    with csv_path.open("r", encoding="utf-8", errors="replace") as f:
        reader = csv.DictReader(f)
        for row in reader:
            parts = [row.get("title", ""), row.get("company_profile", ""), row.get("description", ""), row.get("requirements", "")]
            text = " ".join(p.strip() for p in parts if p and p.strip())
            if not text:
                continue
            texts.append(text)
            labels.append(int(row.get("fraudulent", "0")))
    return texts, labels


def precision_at_recall(y_true: np.ndarray, y_scores: np.ndarray, target_recall: float) -> float:
    precision, recall, _ = precision_recall_curve(y_true, y_scores)
    valid = [p for p, r in zip(precision, recall) if r >= target_recall]
    return float(max(valid)) if valid else 0.0


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dataset-csv", type=Path, default=None, help="Optional EMSCAD-schema CSV path")
    parser.add_argument(
        "--out-onnx",
        type=Path,
        default=Path(__file__).resolve().parent.parent / "backend" / "src" / "main" / "resources" / "models" / "listing_risk_v1.onnx",
    )
    args = parser.parse_args()

    if args.dataset_csv is not None:
        texts, labels = load_emscad_csv(args.dataset_csv)
        source_desc = f"External CSV ({args.dataset_csv.name})"
    else:
        texts, labels = build_benchmark_corpus(seed=42)
        source_desc = "Reproducible synthetic + pattern benchmark corpus (EMSCAD-style risk categories)"

    x_train, x_test, y_train, y_test = train_test_split(
        texts, labels, test_size=0.25, random_state=42, stratify=labels
    )

    pipeline = Pipeline([
        ("tfidf", TfidfVectorizer(
            ngram_range=(1, 2),
            lowercase=True,
            max_features=1200,
            token_pattern=r"[a-zA-Z0-9_@.+-]{2,}",
            sublinear_tf=True,
        )),
        ("clf", LogisticRegression(C=1.5, class_weight="balanced", max_iter=1000, random_state=42)),
    ])
    pipeline.fit(x_train, y_train)

    y_prob = pipeline.predict_proba(x_test)[:, 1]
    y_pred = (y_prob >= 0.5).astype(int)
    pr_auc = float(average_precision_score(y_test, y_prob))
    p_at_r80 = precision_at_recall(np.array(y_test), y_prob, 0.80)
    p_at_r90 = precision_at_recall(np.array(y_test), y_prob, 0.90)
    f1 = float(f1_score(y_test, y_pred))

    in_texts, in_labels = build_indian_eval_sample()
    in_prob = pipeline.predict_proba(in_texts)[:, 1]
    in_pred = (in_prob >= 0.5).astype(int)
    in_pr_auc = float(average_precision_score(in_labels, in_prob))
    in_p_at_r80 = precision_at_recall(np.array(in_labels), in_prob, 0.80)
    in_f1 = float(f1_score(in_labels, in_pred))

    args.out_onnx.parent.mkdir(parents=True, exist_ok=True)
    onnx_model = convert_sklearn(
        pipeline,
        initial_types=[("text_input", StringTensorType([None, 1]))],
        options={id(pipeline.named_steps["clf"]): {"zipmap": False}},
        target_opset=17,
    )
    args.out_onnx.write_bytes(onnx_model.SerializeToString())

    # Verify ONNX parity against scikit-learn
    sess = ort.InferenceSession(str(args.out_onnx), providers=["CPUExecutionProvider"])
    input_name = sess.get_inputs()[0].name
    ort_out = sess.run(None, {input_name: np.array(in_texts, dtype=object).reshape(-1, 1)})
    ort_probs = np.array(ort_out[1])[:, 1]
    max_diff = float(np.max(np.abs(ort_probs - in_prob)))

    metrics = {
        "dataset": source_desc,
        "train_size": len(x_train),
        "test_size": len(x_test),
        "heldout_pr_auc": round(pr_auc, 4),
        "heldout_precision_at_recall_80": round(p_at_r80, 4),
        "heldout_precision_at_recall_90": round(p_at_r90, 4),
        "heldout_f1": round(f1, 4),
        "indian_sample_size": len(in_texts),
        "indian_pr_auc": round(in_pr_auc, 4),
        "indian_precision_at_recall_80": round(in_p_at_r80, 4),
        "indian_f1": round(in_f1, 4),
        "onnx_max_prob_diff": round(max_diff, 8),
        "onnx_path": str(args.out_onnx),
    }
    print(json.dumps(metrics, indent=2))


if __name__ == "__main__":
    main()
