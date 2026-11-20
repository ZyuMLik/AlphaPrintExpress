#!/usr/bin/env python3
"""Run only synthetic APE 1.5.0 through isolated systemd unit."""
import json
import os
from pathlib import Path
import stat
import sys


def main():
    if len(sys.argv) != 2 or os.geteuid() == 0:
        raise SystemExit('STOP: invalid local lab invocation')
    root = Path(sys.argv[1])
    expected = Path.home() / '.local/state/ape-deploy-v07-lab'
    if root != expected or not root.is_dir() or root.is_symlink():
        raise SystemExit('STOP: unexpected lab root')
    secret_file = root / 'lab.json'
    s = secret_file.lstat()
    if not stat.S_ISREG(s.st_mode) or s.st_uid != os.geteuid() or s.st_mode & 0o077:
        raise SystemExit('STOP: invalid credential file')
    with secret_file.open('rb') as stream:
        data = stream.read(16385)
    if len(data) > 16384:
        raise SystemExit('STOP: configuration too large')
    values = json.loads(data.decode('utf-8'))
    required = {'SPRING_DATASOURCE_URL', 'SPRING_DATASOURCE_USERNAME',
                'SPRING_DATASOURCE_PASSWORD', 'SPRING_JPA_HIBERNATE_DDL_AUTO',
                'SPRING_SQL_INIT_MODE', 'SPRING_FLYWAY_ENABLED', 'APE_REMEMBER_ME_KEY'}
    if set(values) != required or any(not isinstance(v, str) or not v for v in values.values()):
        raise SystemExit('STOP: invalid configuration')
    if values['SPRING_DATASOURCE_URL'] != 'jdbc:mysql://127.0.0.1:13309/ape_v2_dev?useSSL=false&serverTimezone=UTC':
        raise SystemExit('STOP: non-synthetic datasource')
    if (values['SPRING_JPA_HIBERNATE_DDL_AUTO'] != 'validate' or
        values['SPRING_SQL_INIT_MODE'] != 'never' or
        values['SPRING_FLYWAY_ENABLED'] != 'false'):
        raise SystemExit('STOP: database write protection missing')
    env = {k: v for k, v in os.environ.items()
           if not k.startswith(('SPRING_', 'APE_', 'LAB_DB_'))
           and k not in ('JAVA_TOOL_OPTIONS', 'JDK_JAVA_OPTIONS', 'MYSQL_PWD')}
    env.update(values)
    args = ['/usr/bin/java', '-Xmx384m', '-jar', str(root / 'current' / 'ape.jar'),
            '--server.address=127.0.0.1', '--server.port=18089',
            '--spring.config.additional-location=file:' + str(root / 'current' / 'application.properties'),
            '--spring.jpa.hibernate.ddl-auto=validate', '--spring.sql.init.mode=never',
            '--spring.flyway.enabled=false', '--ape.papers.write-mode=paused',
            '--ape.papers.protected-editor.enabled=false',
            '--ape.papers.protected-editor.legacy-writers-drained=false']
    os.execve('/usr/bin/java', args, env)


if __name__ == '__main__':
    main()
