#!/usr/bin/env python3
"""Local isolated systemd lab runner; reads protected JSON and execs Java."""
import json
import os
from pathlib import Path
import stat
import sys


def main():
    if len(sys.argv) != 2 or os.geteuid() == 0:
        raise SystemExit('STOP: invalid local lab invocation')
    root = Path(sys.argv[1])
    if not str(root).startswith('/tmp/ape-deploy-systemd-lab-') or not root.is_dir() or root.is_symlink():
        raise SystemExit('STOP: invalid lab root')
    secret_file = root / 'lab.json'
    s = secret_file.lstat()
    if not stat.S_ISREG(s.st_mode) or s.st_uid != os.geteuid() or (s.st_mode & 0o077):
        raise SystemExit('STOP: invalid lab credential file permissions')
    with secret_file.open('rb') as f:
        raw = f.read(16385)
    if len(raw) > 16384:
        raise SystemExit('STOP: invalid lab configuration size')
    values = json.loads(raw.decode('utf-8'))
    required = {'SPRING_DATASOURCE_URL', 'SPRING_DATASOURCE_USERNAME',
                'SPRING_DATASOURCE_PASSWORD', 'SPRING_JPA_HIBERNATE_DDL_AUTO',
                'SPRING_SQL_INIT_MODE', 'SPRING_FLYWAY_ENABLED', 'APE_REMEMBER_ME_KEY'}
    if set(values) != required or any(not isinstance(v, str) or not v for v in values.values()):
        raise SystemExit('STOP: invalid lab configuration')
    if not values['SPRING_DATASOURCE_URL'].startswith('jdbc:mysql://127.0.0.1:13309/ape_v2_dev?'):
        raise SystemExit('STOP: unexpected lab datasource')
    if values['SPRING_JPA_HIBERNATE_DDL_AUTO'] != 'validate' or values['SPRING_SQL_INIT_MODE'] != 'never' or values['SPRING_FLYWAY_ENABLED'] != 'false':
        raise SystemExit('STOP: unsafe lab database setting')
    env = os.environ.copy()
    for key in list(env):
        if key.startswith(('SPRING_', 'APE_', 'LAB_DB_')) or key in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS'):
            del env[key]
    env.update(values)
    java = '/usr/bin/java'
    args = [java, '-Xmx384m', '-jar', str(root / 'current' / 'ape.jar'),
            '--server.address=127.0.0.1', '--server.port=18089',
            '--spring.config.additional-location=file:' + str(root / 'current' / 'application.properties'),
            '--spring.jpa.hibernate.ddl-auto=validate', '--spring.sql.init.mode=never',
            '--spring.flyway.enabled=false', '--ape.papers.write-mode=protected',
            '--ape.papers.protected-editor.enabled=true',
            '--ape.papers.protected-editor.legacy-writers-drained=true']
    os.execve(java, args, env)


if __name__ == '__main__':
    main()
