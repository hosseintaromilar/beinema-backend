#!/usr/bin/env python3
"""Read-only account counts in the two databases; no names or hashes printed."""

import subprocess


def query(container, database, sql):
    command = [
        "docker", "exec", container, "sh", "-c",
        'mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -B ' + database + ' -e "$1"',
        "sh", sql,
    ]
    return subprocess.check_output(command, text=True, stderr=subprocess.DEVNULL).strip()


for label, container, database in (
    ("production", "beinema-db-1", "beinema"),
    ("test", "beinema-test-db-1", "beinema_test"),
):
    print(label + " active admins:", query(container, database,
        "SELECT COUNT(*) FROM users WHERE role='ADMIN' AND status='ACTIVE' AND deleted=0"))
    print(label + " test.admin accounts:", query(container, database,
        "SELECT COUNT(*) FROM users WHERE username='test.admin'"))
