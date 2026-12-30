"""Deployment-surface smoke tests for the consolidated OMEGAPLUS engine package."""
from importlib import import_module


ENGINE_MODULES = (
    "omegaplus_engine.data.adapters_wfd",
    "omegaplus_engine.models.dixon_coles",
    "omegaplus_engine.models.multimarket_poisson",
    "omegaplus_engine.strategy.workflow",
    "omegaplus_engine.validation.walk_forward",
)


def test_consolidated_engine_modules_import_cleanly():
    for module_name in ENGINE_MODULES:
        assert import_module(module_name).__name__ == module_name
