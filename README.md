# AION 1.5 • teste de compatibilidade

Pacote de teste br.app.aion.review15, independente do Lab. Nunca desative as proteções do Android. Este protótipo não foi validado contra a interface de produção da IQ. Não use com dinheiro real. A identidade do usuário não prova o saldo selecionado. A identificação é visual e semântica na página, sem garantia do servidor.

A revisão automática é o modo inicial. Ao completar 3/3 com direção definida, o AION prepara a prévia local. Só tenta abrir a janela nativa se encontrar um botão exclusivo de prévia ou um botão direcional explicitamente identificado como abertura de confirmação, com semântica de diálogo, sem envio de formulário, par de moedas selecionado, valor e expiração legíveis. A janela é inspecionada uma vez sem confirmar nem cancelar. Esses sinais são heurísticos, testados em tela sintética, e não garantem o comportamento da corretora. Não foi possível verificar a disponibilidade desses controles na plataforma em produção. Uma prévia local não é ordem pendente. Se o modo de um clique estiver ativo, um toque manual na direção pode enviar uma ordem imediatamente. Acompanhamento visual e prazo interno não reproduzem o prazo da IQ. Nenhuma repetição automática do clique de prévia se o retorno estiver incerto.

Use a prática para validar e não ative o botão Demo para testar a revisão. Demo conserva o fluxo separado e opcional da versão anterior, que pode efetuar uma operação de prática. Para a revisão basta aguardar 3/3.

O Diário mostra a última projeção definida por prazo com horário, estado do clique e conferência separados. Falta de clique não é falha de análise. A comparação de amostras considera todo o traçado extraído. O modelo continua exigindo dados comparáveis. Esta instalação não importa registros de versões anteriores.

Use a conta de prática, escolha um único par de moedas binário, valor virtual e vencimento. Feche o seletor e toque em Demo. Se a página expuser os controles compatíveis, confira o resumo e toque em Ativar para uma tentativa. Não altere o gráfico ou a conta. Após três leituras válidas, o app solicita um clique se a projeção for definida, o foco estiver na sala e a conta e o bilhete não tiverem mudado. Uma tentativa por ativação. A análise funciona nos dois ambientes. Falhas temporárias preservam o estágio por três novas capturas com intervalo de três segundos. O botão Demo consulta o bilhete durante a leitura, sem reiniciar a rodada. O clique de prática aceita o tipo ativo indicado pelo controle da página, inclusive atributos de modo ativo sem texto visível. Não foi confirmado se a IQ expõe esses atributos. Exige identificação positiva de prática e o mesmo par e valor de entrada. Usa a expiração vigente na IQ no instante da tentativa, mesmo se a plataforma a alterar. Não depende da localização do relógio ou do valor do saldo. Após uma solicitação de clique, a leitura pausa para conferência. Não há repetição de clique. O app tenta abrir o histórico de trading após a solicitação. Controles desenhados em canvas, em outro idioma ou sem identificação acessível podem impedir a integração.

Somente o histórico da IQ confirma a execução e o resultado. O Diário diferencia intenção, bloqueio e solicitação de clique. Não há confirmação automática da aceitação nem importação do desfecho. Nunca repita a tentativa sem conferir o histórico. A ausência de retorno não prova que a operação falhou. Os dados do teste demo não entram no placar do simulador. Não há execução automática em conta real.

O teste test-practice.cjs usa Playwright com Chrome e uma página sintética interceptada localmente, sem conexão com a corretora. A validação em um Galaxy com a plataforma permanece pendente.

## Modo local herdado do Lab


## Rodadas

Abra a sala da IQ, mantenha o mesmo ativo e escala em primeiro plano. O leitor procura uma linha clara ou velas verdes/vermelhas no centro do gráfico. Em janela vertical pressupõe a sala girada no sentido horário. Área permite correção opcional. São três capturas separadas por 24 segundos. Se a imagem estiver ausente ou congelada, tenta novamente. A interrupção do app, troca de orientação ou pausa invalida uma projeção aberta. O estado térmico moderado pausa o app até esfriar e o usuário retomar.

A janela virtual padrão é de 10 minutos a partir da projeção. Para mudar, toque em Pausar, segure Diário, escolha 1, 5 ou 10 minutos e toque em Retomar. Cada prazo tem um modelo independente. Toque em Diário para ver os registros recentes e role o texto dentro da faixa. Voltar retorna ao acompanhamento. O app não mantém a tela ligada.

O aplicativo não conhece o ativo, a escala, o prazo da IQ ou a cotação. Ele confronta o fim do traçado (centro da última vela no modo velas) com uma referência visual anterior. Pressupõe histórico comum suficiente para alinhar escala e deslocamento. Uma projeção pode ser classificada incorretamente. Alterações de escala, troca de ativo, menus, pouco histórico, atraso da página e repetições podem distorcer o resultado. Prefira mostrar um intervalo superior ao prazo da simulação. Sem correspondência, com atraso da captura superior a dois segundos ou movimento abaixo da margem, a rodada é inconclusiva.

## Experimento

O diário salva referência visual, horários, fase, versão, projeções ativa e alternativa e quatro sinais normalizados antes da conferência. A hipótese usa tendência, deslocamento, impulso recente e posição entre extremos, escalados pela variação do traçado. O prazo determina quando medir o resultado e qual conjunto de pesos usar. Escore absoluto abaixo de 0,18 pula a janela. O ajuste da alternativa usa dez desfechos válidos, com atualização dos pesos pelo erro. Nos dez resultados válidos seguintes os dois modelos ficam fixos nas mesmas janelas selecionadas pela regra ativa. A alternativa substitui a regra se acertar pelo menos sete e superar a ativa. Critério experimental sem garantia de desempenho. O placar geral inclui as duas fases. A validação da regra ativa conta apenas os blocos de comparação. Tentativas anteriores às três amostras válidas não são projeções.

Histórico recente limitado a cerca de 12 mil caracteres por prazo. Pesos e totais locais persistem entre sessões. Cada prazo agrupa todos os gráficos analisados. A análise visual não salva nem transmite imagens. A página da IQ usa sua própria conexão. Sem serviço em segundo plano, ADB ou Termux.

## Teste de compilação

Gradle 8.11.1, SDK 35, JDK 17. O fluxo no GitHub testa o leitor e a simulação com dados sintéticos, compila e verifica a assinatura temporária. Testes locais não medem acurácia de mercado ou consumo no aparelho.
