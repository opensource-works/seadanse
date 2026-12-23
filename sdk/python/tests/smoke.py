"""Checks an installed copy of the package. Sends nothing."""

import platform

from seadanse import Seadanse, __version__

client = Seadanse("smoke-test")
assert callable(client.generate_video)
print(f"seadanse {__version__} loaded on Python {platform.python_version()}")
