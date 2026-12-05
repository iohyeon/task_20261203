#!/usr/bin/env python3
"""Keep only test case results from a JUnit XML report; drop host names, logs and local paths."""

import sys
import xml.etree.ElementTree as ET


def sanitize(path):
    tree = ET.parse(path)
    root = tree.getroot()
    root.attrib.pop("hostname", None)
    for tag in ("system-out", "system-err", "properties"):
        for node in root.findall(tag):
            root.remove(node)
    for case in root.findall("testcase"):
        for failure in case.findall("failure"):
            failure.text = None
            message = failure.get("message", "")
            failure.set("message", message.split(" at ", 1)[0][:300])
    tree.write(path, encoding="unicode", xml_declaration=True)


if __name__ == "__main__":
    for file in sys.argv[1:]:
        sanitize(file)
