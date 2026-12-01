# QuorumLab Dashboard

React/TypeScript UI для локального Java lab service. Полный запуск и ограничения — [SHOWCASE](../docs/SHOWCASE.md).

Node24.22.1; в PowerShell из этой директории:

```powershell
npm ci --ignore-scripts
npm test
npm run build
```

`dist/` раздаётся `quorum-lab` с того же origin, что и `/api`. Не открывайте index.html как file:// и не подключайте Vite к production-узлам. `npm run dev` предназначен только для работы над статическим UI; интегрированное демо использует собранные assets и Java server.

Vitest/jsdom проверяет компоненты без UI-автоматизации. Browser layout/keyboard acceptance отмечается отдельно; наличие зелёных unit tests не означает визуальную проверку.
