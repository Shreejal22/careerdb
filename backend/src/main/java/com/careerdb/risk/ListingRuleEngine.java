package com.careerdb.risk;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic risk-signal rules for job listings (Spec F12).
 * Produces neutral, inspectable signals and concrete user verification checks.
 */
@org.springframework.stereotype.Component
public class ListingRuleEngine {

    private static final Set<String> FREE_MAIL_DOMAINS = Set.of(
            "gmail.com", "yahoo.com", "yahoo.co.in", "outlook.com", "hotmail.com", "live.com", "proton.me", "protonmail.com"
    );

    private static final Set<String> KNOWN_ATS_AND_BOARDS = Set.of(
            "greenhouse.io", "lever.co", "myworkdayjobs.com", "ashbyhq.com", "smartrecruiters.com",
            "icims.com", "jobvite.com", "bamboohr.com", "linkedin.com", "naukri.com", "indeed.com", "wellfound.com"
    );

    private static final Pattern PAYMENT_PATTERN = Pattern.compile(
            "\\b(registration fee|security deposit|caution deposit|training fee|kit charge|laptop deposit|id card charge|processing fee|verification fee|refundable fee|pay rs\\.?\\s*\\d|pay inr\\s*\\d|deposit rs\\.?\\s*\\d|unlock amount|pay via (?:upi|gpay|phonepe|paytm))\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern EXCESSIVE_PII_PATTERN = Pattern.compile(
            "\\b(aadhaar|aadhar|pan card|bank passbook|bank account details|share otp|otp verification|passport scan)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern MESSAGING_ONLY_PATTERN = Pattern.compile(
            "(wa\\.me/|\\bwhatsapp\\s+(?:only|on|at|\\+?\\d)|\\btelegram\\b|t\\.me/)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern EMAIL_EXTRACT = Pattern.compile(
            "([A-Za-z0-9._%+-]+@([A-Za-z0-9.-]+\\.[A-Za-z]{2,}))"
    );

    private static final Pattern UNREALISTIC_PAY_PATTERN = Pattern.compile(
            "(\\b(?:earn|guaranteed)\\b.{0,30}\\b(?:daily|per day|weekly|per hour)\\b|\\bno interview\\b.{0,25}\\b(?:offer|joining)\\b|\\b100%\\s+(?:job|placement)\\s+guarantee\\b)",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern URGENCY_PATTERN = Pattern.compile(
            "\\b(limited slots|closing in \\d+ hours|pay today|urgent hiring.*today|offer expires today|immediate slot lock)\\b",
            Pattern.CASE_INSENSITIVE
    );

    public List<RiskSignal> evaluate(String listingText, String companyName, String contactEmail, String applyUrl) {
        List<RiskSignal> signals = new ArrayList<>();
        String text = listingText == null ? "" : listingText;
        String lower = text.toLowerCase(Locale.ROOT);

        if (PAYMENT_PATTERN.matcher(text).find()) {
            signals.add(new RiskSignal(
                    "PAYMENT_REQUEST",
                    "HIGH",
                    "Requests upfront fee or deposit",
                    "The listing mentions registration, training, ID, kit, or verification payments.",
                    "Legitimate employers do not charge candidates fees to interview or receive an offer. Verify directly via the company's official careers page.",
                    0.42
            ));
        }

        if (EXCESSIVE_PII_PATTERN.matcher(text).find()) {
            signals.add(new RiskSignal(
                    "EXCESSIVE_PII_UPFRONT",
                    "HIGH",
                    "Requests sensitive ID or banking details early",
                    "The text asks for Aadhaar, PAN, bank details, or OTP upfront.",
                    "Wait until a verified offer and official HR onboarding portal before sharing government IDs or banking details.",
                    0.35
            ));
        }

        if (MESSAGING_ONLY_PATTERN.matcher(text).find()) {
            signals.add(new RiskSignal(
                    "MESSAGING_APP_ONLY",
                    "MEDIUM",
                    "Directs candidates to WhatsApp or Telegram",
                    "Communication relies on informal messaging apps instead of an official ATS or company portal.",
                    "Check if the company lists this role on its own website and request communication from a verified corporate domain.",
                    0.24
            ));
        }

        List<String> detectedDomains = extractContactDomains(text, contactEmail);
        boolean hasFreeMail = detectedDomains.stream().anyMatch(FREE_MAIL_DOMAINS::contains);
        if (hasFreeMail) {
            signals.add(new RiskSignal(
                    "FREE_MAIL_CONTACT",
                    "MEDIUM",
                    "Uses a free consumer email address",
                    "Contact details use a free email provider (e.g., Gmail/Yahoo/Outlook) instead of a corporate domain.",
                    "Confirm whether the recruiter has an official company domain address listed on LinkedIn or the company's website.",
                    0.20
            ));
        }

        String mismatchDetail = checkDomainMismatch(companyName, detectedDomains, applyUrl);
        if (mismatchDetail != null) {
            signals.add(new RiskSignal(
                    "DOMAIN_MISMATCH",
                    "HIGH",
                    "Contact or apply domain does not match claimed company",
                    mismatchDetail,
                    "Compare the contact email or application host against the official domain of the named company.",
                    0.30
            ));
        }

        if (UNREALISTIC_PAY_PATTERN.matcher(text).find()) {
            signals.add(new RiskSignal(
                    "UNREALISTIC_PAY",
                    "MEDIUM",
                    "Promises guaranteed placement or unusually high daily/weekly pay",
                    "The posting promises guaranteed offers without interviews or unusually high daily/hourly earnings.",
                    "Cross-check typical compensation for this role on CareerDB or company career pages before proceeding.",
                    0.22
            ));
        }

        if (URGENCY_PATTERN.matcher(text).find()) {
            signals.add(new RiskSignal(
                    "URGENCY_PRESSURE",
                    "LOW",
                    "Uses high-urgency pressure phrasing",
                    "Phrasing pushes immediate action or payment within hours to avoid losing a slot.",
                    "Take time to independently verify the company and hiring manager rather than rushing into quick actions.",
                    0.14
            ));
        }

        boolean mentionsGenericMnc = lower.contains("reputed mnc") || lower.contains("top mnc") || lower.contains("leading mnc");
        boolean noNamedCompany = (companyName == null || companyName.isBlank()) && mentionsGenericMnc;
        if (noNamedCompany || text.trim().length() < 80) {
            signals.add(new RiskSignal(
                    "VAGUE_IDENTITY",
                    "LOW",
                    "Missing specific company or role details",
                    "The listing omits verifiable employer identity or concrete day-to-day responsibilities.",
                    "Ask for the exact legal company name, role description, and an official careers link before applying.",
                    0.12
            ));
        }

        return signals;
    }

    private static List<String> extractContactDomains(String text, String contactEmail) {
        List<String> domains = new ArrayList<>();
        if (contactEmail != null && contactEmail.contains("@")) {
            domains.add(contactEmail.substring(contactEmail.indexOf('@') + 1).trim().toLowerCase(Locale.ROOT));
        }
        Matcher m = EMAIL_EXTRACT.matcher(text);
        while (m.find()) {
            domains.add(m.group(2).trim().toLowerCase(Locale.ROOT));
        }
        return domains;
    }

    private static String checkDomainMismatch(String companyName, List<String> contactDomains, String applyUrl) {
        if (companyName == null || companyName.isBlank()) {
            return null;
        }
        String stem = companyName.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        if (stem.length() < 3) {
            return null;
        }

        for (String dom : contactDomains) {
            if (FREE_MAIL_DOMAINS.contains(dom) || isKnownBoardOrAts(dom)) {
                continue;
            }
            String domCompact = dom.replaceAll("[^a-z0-9]", "");
            if (!domCompact.contains(stem) && !stem.contains(dom.split("\\.")[0].replaceAll("[^a-z0-9]", ""))) {
                return "Claimed company '" + companyName.trim() + "' does not match contact domain '" + dom + "'.";
            }
        }

        if (applyUrl != null && !applyUrl.isBlank()) {
            try {
                URI uri = URI.create(applyUrl.trim().startsWith("http") ? applyUrl.trim() : "https://" + applyUrl.trim());
                String host = uri.getHost();
                if (host != null && !host.isBlank() && !isKnownBoardOrAts(host)) {
                    String hostCompact = host.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
                    if (!hostCompact.contains(stem)) {
                        return "Claimed company '" + companyName.trim() + "' does not match apply host '" + host + "'.";
                    }
                }
            } catch (Exception ignored) {
                // Ignore malformed optional URL
            }
        }
        return null;
    }

    private static boolean isKnownBoardOrAts(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        return KNOWN_ATS_AND_BOARDS.stream().anyMatch(lower::endsWith);
    }

    public record RiskSignal(
            String code,
            String severity,
            String title,
            String detail,
            String suggestedCheck,
            double weight
    ) {}
}
