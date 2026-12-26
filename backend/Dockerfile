FROM python:3.12-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1

WORKDIR /srv/sazehban
COPY pyproject.toml ./
COPY app ./app
RUN pip install --no-cache-dir .

RUN groupadd --system --gid 10001 sazehban \
    && useradd --system --uid 10001 --gid sazehban --create-home sazehban
USER 10001:10001

EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000", "--no-access-log"]
