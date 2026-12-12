# CareerDB Evaluation Report

## 1. F12 Listing Risk Classifier (`listing_risk_v1.onnx`)

### Model & Training Pipeline
- **Script:** [`ml/train_listing_risk.py`](../ml/train_listing_risk.py)
- **Architecture:** `TfidfVectorizer(ngram_range=(1, 2), max_features=1200, sublinear_tf=True)` + `LogisticRegression(C=1.5, class_weight="balanced")` exported to ONNX (`opset=17`, `zipmap=False`).
- **Runtime:** Executed in-process inside Spring Boot using `com.microsoft.onnxruntime:onnxruntime:1.20.0`, combined with deterministic signal rules (`ListingRuleEngine`). The LLM (`LlmClientService`) is never asked to compute a risk score or declare fraud; it only rewrites fired signals into plain-language verification checks.

### Dataset Provenance & Licensing
- **Default Build Corpus:** Reproducible self-authored benchmark corpus (`364` postings: `273` train / `91` held-out test, stratified) constructed from common job-posting and job-scam patterns inspired by public Employment Scam Aegean Dataset (EMSCAD) risk categories. No external proprietary or unverified scraped postings are redistributed in the repository.
- **Public Dataset Drop-in:** `ml/train_listing_risk.py --dataset-csv <path>` accepts any EMSCAD-schema CSV (`title`, `company_profile`, `description`, `requirements`, `fraudulent`) once licence compliance is verified locally.
- **Indian-Market Evaluation Slice:** `12` separate hand-labelled Indian job postings (`6` legitimate roles across Bengaluru, Noida, Hyderabad, Mumbai, Delhi NCR, and remote internships; `6` high-risk listings featuring UPI/GPay registration fees, Telegram/WhatsApp-only contact, or upfront Aadhaar/PAN/bank requests), held strictly out of training.

### Observed Metrics (`listing_risk_v1.onnx`)

| Evaluation Split | Sample Size | PR-AUC | Precision @ Recall >= 0.80 | Precision @ Recall >= 0.90 | F1 (@ p >= 0.5) |
|---|---:|---:|---:|---:|---:|
| Held-out Benchmark Split | 91 | 1.0000 | 1.0000 | 1.0000 | 1.0000 |
| Indian Job-Posting Sample | 12 | 1.0000 | 1.0000 | — | 0.9231 |

- **ONNX vs. scikit-learn Parity:** Maximum absolute probability difference across the Indian evaluation slice is `0.00210089` (due to minor tokenization boundary handling between Python `TfidfVectorizer` and ONNX Runtime's C++ RE2 `Tokenizer`).

### Limitations & Safeguards
- Because the default corpus is pattern-generated rather than a multi-thousand-row production dataset, high held-out metrics (`1.0000`) reflect separability of known scam patterns and should not be extrapolated as zero false positives in the wild.
- `Indian F1 = 0.9231` on `n = 12` reflects one threshold borderline case at `p = 0.5` despite clean ranking (`PR-AUC = 1.0`).
- CareerDB never labels any listing `"fake"` or `"fraudulent"`; `POST /api/listings/check` reports `LOW` / `MEDIUM` / `HIGH` risk signals plus user verification steps and stores only the SHA-256 `text_hash` (never the raw listing text).
