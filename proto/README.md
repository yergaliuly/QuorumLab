# Peer RPC schemas

[raft_v1.proto](raft_v1.proto) задаёт envelope v1 и peer service. Gradle генерирует Java в `quorum-transport/build/generated/`; generated files не коммитятся.

`Deliver → Receipt` означает только приём в очередь. Raft VoteResponse/AppendResponse — отдельные envelopes, выпускаемые core после нужной persistence completion. Cluster/node/version/recipient и размеры проверяет EnvelopeCodec. Plaintext transport предназначен для доверенной локальной/отдельной Docker-сети; идентификаторы не являются аутентификацией.
