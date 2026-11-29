# CLAUDE.md

@AGENTS.md

## Específico do Claude Code
- Use Grep/Glob (respeitam `.gitignore` e `.ignore`) em vez de `Get-ChildItem -Recurse`/`cat`.
- Read com `offset`/`limit` quando já souber o trecho; não releia um arquivo que acabou de editar.
- Comandos longos (`test.ps1 -Full`, `build-windows.ps1`) em background; leia só o resumo impresso.
- Subagente `Explore` só para varreduras amplas cuja conclusão baste; nunca vários em paralelo sem necessidade.
- Memória persistente: registre apenas o que não está no repositório; decisões de projeto vão para `docs/NOTES.md`.
