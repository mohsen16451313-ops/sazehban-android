import base64

import pytest

from app.media.image_providers import (
    ImageProvider,
    ImageProviderUnavailable,
    _decode_png,
    configured_image_providers,
    image_provider_ready,
)


def test_image_provider_config_is_sorted_and_secret_is_not_embedded(monkeypatch):
    raw = '[{"provider_key":"b","base_url":"https://b.example/v1","model":"m2","api_key_env":"B_KEY","priority":20},{"provider_key":"a","base_url":"https://a.example/v1","model":"m1","api_key_env":"A_KEY","priority":1}]'
    providers = configured_image_providers(raw)
    assert [item.provider_key for item in providers] == ["a", "b"]
    monkeypatch.setenv("A_KEY", "secret-value")
    assert image_provider_ready(providers)


def test_image_provider_config_rejects_plain_public_http():
    raw = '[{"provider_key":"bad","base_url":"http://public.example/v1","model":"m","api_key_env":"KEY"}]'
    with pytest.raises(ValueError):
        configured_image_providers(raw)


def test_image_provider_config_rejects_duplicate_keys():
    raw = '[{"provider_key":"same","base_url":"https://one.example/v1","model":"m","api_key_env":"K"},{"provider_key":"same","base_url":"https://two.example/v1","model":"m","api_key_env":"K"}]'
    with pytest.raises(ValueError):
        configured_image_providers(raw)


def test_image_provider_requires_server_secret_when_auth_is_enabled(monkeypatch):
    monkeypatch.delenv("IMAGE_TEST_KEY", raising=False)
    provider = ImageProvider(
        provider_key="test", base_url="https://images.example/v1",
        model="model", api_key_env="IMAGE_TEST_KEY",
    )
    assert image_provider_ready((provider,)) is False
    monkeypatch.setenv("IMAGE_TEST_KEY", "server-secret")
    assert image_provider_ready((provider,)) is True


def test_provider_response_requires_valid_png_base64():
    image = b"\\x89PNG\\r\\n\\x1a\\n" + (b"x" * 1024)
    result = _decode_png({"data": [{"b64_json": base64.b64encode(image).decode("ascii")}]})
    assert result == image
    with pytest.raises(ImageProviderUnavailable):
        _decode_png({"data": [{"b64_json": "not-base64"}]})
    with pytest.raises(ImageProviderUnavailable):
        _decode_png({"data": [{"b64_json": base64.b64encode(b"not png" * 200).decode("ascii")}]})
