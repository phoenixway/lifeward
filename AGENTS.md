# Робота з телефона

Якщо робоче середовище — Android або Termux (зокрема шлях проєкту починається з `/storage/self/primary/`), запускай збірки й тести лише в хмарі через GitHub Actions. Не запускай на телефоні Gradle, Gradle Wrapper, локальні тести чи цілі Makefile, що викликають збірку.

Workflow `Android` запускається після push і вручну через GitHub Actions. Перевіряй результат для відповідного коміту через `gh run list` і `gh run view`.
