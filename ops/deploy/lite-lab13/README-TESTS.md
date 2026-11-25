# Воспроизведение локальных тестов Lite 1.3.6

Исходники распространяются отдельно от установочного комплекта. Выполняйте команды из корня распакованного архива под обычным Linux-пользователем с Bash, Python 3, zip, unzip, procfs, flock и GNU coreutils. SSH, systemd и MySQL в тестах подменены. Службы и БД не нужны.

    sha256sum -c --strict SHA256SUMS
    bash ops/deploy/test-ape-deploy-lite.sh
    bash ops/deploy/lite-lab13/test-lab13.sh --baseline
    bash ops/deploy/lite-lab13/test-lab13.sh --previous
    bash ops/deploy/lite-lab13/test-lab13.sh

Ожидается 42 PASS в базовой регрессии, 12 PASS в режиме --baseline, 25 PASS в режиме --previous и 29 PASS при полном лабораторном прогоне. Полный прогон включает прежние 25. Для проверки сигнала тесты намеренно завершают только созданные ими локальные процессы контроллера через SIGKILL. Во всех командах ожидается код 0. Положительным HTTP-сценариям с реальным запуском Python отведено 30 секунд.

Воспроизведение установочного архива из исходников, с GNU tar и gzip:

    work=$(mktemp -d)
    name=ape-deploy-lite-lab13-1.3.6
    bash ops/deploy/lite-lab13/build-bundle.sh "$work/$name"
    tar --sort=name --mtime=@0 --numeric-owner --owner=0 --group=0 -C "$work" -cf - "$name" | gzip -n > "$name.tar.gz"
    sha256sum "$name.tar.gz"
