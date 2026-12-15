# Diagnóstico do traçado do AION

O diagnóstico abre uma captura local feita com o Galaxy em retrato. Ele segue a curva até perto do ponto verde e procura impulso, recuo e retomada. As duas referências retornadas são o extremo do impulso e o extremo do recuo, em coordenadas da imagem normalizada.

```bash
python scripts/aion-diagnostico-tracado.py caminho/da/captura.png
python -m unittest discover -s tests -p 'test_aion_grafico.py'
```

Requer Python 3 e ImageMagick. O diagnóstico escreve JSON na saída padrão. `PADRAO_VISUAL` identifica uma estrutura candidata para revisão. Ele não é uma ordem de operação. `SEM_PADRAO` indica que a curva extraída não confirmou uma única direção. `INCONCLUSIVA` indica que a captura não pôde ser analisada.

O ruído de referência é estimado pela variação recente do traçado em pixels. Ele depende do zoom e do recorte e não é uma estimativa de volatilidade financeira. O diagnóstico atual foi calibrado para o layout das capturas do Galaxy em retrato, com linha clara e ponto verde. A estrutura candidata ainda precisa ser comparada com exemplos rotulados. Validação de tempo, ativo e execução continuam fora deste script.

## Leitura ao vivo no Galaxy

Com o ADB conectado ao próprio Galaxy, execute o diagnóstico com o gráfico aberto no Chrome.

```bash
python scripts/aion-diagnostico-tracado.py --ao-vivo --abrir-chrome --segundos 150
```

O registro local `aion-leitura-visual.jsonl` inclui os quadros analisados e o resumo da rodada. O programa não salva nem envia as capturas neste modo. Quando o traçado não está disponível, registra a falha e aguarda a próxima captura. O modo ao vivo foi testado com ADB simulado e capturas reais salvas. A validação completa no aparelho continua pendente.

## Uma tentativa na conta demo

O modo demo usa `aion_leitor_v6.py` e `aion_visual.py` na mesma pasta. O executor precisa de um perfil de acessibilidade da IQ Option configurado para o Chrome no Galaxy. O perfil identifica o contexto da plataforma, a conta de prática ativa, o ativo, o valor, os botões e o recibo. A ausência de perfil, uma conta ambígua ou a falta de qualquer verificação bloqueia o toque.

```bash
python scripts/aion-diagnostico-tracado.py --ao-vivo --abrir-chrome --ensaio-demo --ativo 'TAO (OTC)' --valor 1
```

O ensaio termina em `DEMO_CONFERIDA` se cinco capturas coerentes da mesma janela tiverem sido coletadas, os dois últimos quadros mantiverem a direção e a checagem final deixar pelo menos 12 segundos úteis. Para permitir uma tentativa no mesmo tipo de rodada, troque `--ensaio-demo` por `--executar-uma-demo`. Use o ativo e o valor exatos da tela demo. O resultado `ORDEM_DEMO_CONFIRMADA` inclui o identificador do novo recibo. `ORDEM_DEMO_SEM_RECIBO` indica resultado indeterminado e encerra a rodada sem repetir o toque.

Foram testados localmente com simuladores os bloqueios de conta real e tempo insuficiente, a perda de coerência, o ensaio sem toque e uma tentativa sem recibo. A configuração do perfil e o caminho de recibo ainda precisam ser validados no Galaxy.
