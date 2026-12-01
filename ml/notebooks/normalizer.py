import re

ORGANIZATION_MAP = {
    r"(kb\s*국민은행|국민\s*은행)": "KB국민은행",
    r"(신한\s*은행)": "신한은행",
    r"(우리\s*은행)": "우리은행",
    r"(하나\s*은행)": "하나은행",
    r"(농협|nh\s*은행)": "농협은행",
}

URL_NORMALIZATION = {
    r"hxxps://": "https://",
    r"hxxp://": "http://",
}

PHONE_PATTERN = re.compile(
    r"(\d{2,3})[-.\s]?(\d{3,4})[-.\s]?(\d{4})"
)


def normalize_whitespace(text):
    return re.sub(r"\s+", " ", text).strip()


def normalize_case(text):
    return text.lower()


def normalize_url(text):
    for p, r in URL_NORMALIZATION.items():
        text = re.sub(p, r, text, flags=re.IGNORECASE)
    return text


def normalize_phone(text):
    return PHONE_PATTERN.sub(
        lambda m: f"{m.group(1)}{m.group(2)}{m.group(3)}",
        text
    )


def normalize_organization(text):
    for p, r in ORGANIZATION_MAP.items():
        text = re.sub(p, r, text, flags=re.IGNORECASE)
    return text


def normalize_special_characters(text):
    text = text.replace("\u200b", "")
    text = text.replace("\ufeff", "")
    return text


def normalize(text):
    text = normalize_special_characters(text)
    text = normalize_case(text)
    text = normalize_url(text)
    text = normalize_phone(text)
    text = normalize_organization(text)
    text = normalize_whitespace(text)
    return text