"""M2-203: stub; the rules come with .github/workflows/dependency-submission.yml."""

WORKFLOW = ".github/workflows/dependency-submission.yml"
PATHS: list[str] = []


def matches(pattern: str, path: str) -> bool:
    return False


def problems(root: object = None) -> list[str]:
    return []
