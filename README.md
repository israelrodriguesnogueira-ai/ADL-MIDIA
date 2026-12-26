# AION para Android • projeto de teste

Esta pasta contém o código-fonte. É preciso compilar antes de instalar. A compatibilidade da sala da IQ com o Android WebView e o comportamento térmico precisam ser testados no aparelho.

## Uso no Galaxy

1. Encerre o monitor antigo e pare a sessão do Termux que capturava a tela. Se o aparelho estiver quente, aguarde esfriar. Este app não exige depuração, ADB ou Termux.
2. Abra o AION. A página oficial da IQ abre em uma WebView. Se a corretora não aceitar o acesso por essa janela, não prossiga. O aplicativo não substitui o login oficial.
3. Com o gráfico aberto, toque em **Área** e marque o trecho do gráfico até a última cotação. Exclua valores da conta, outros painéis, botões e barras do sistema.
4. Use **Auto**, **Linha** ou **Velas**. Toque em **Ler 3×**. Mantenha o mesmo ativo, escala, orientação e período durante as três amostras, separadas por cinco segundos.
5. Se houver movimento consistente, o AION abre uma revisão local por 30 segundos. Ela descreve o que ocorreu, sem prever o vencimento. **Fechar** encerra apenas a revisão.
6. A revisão não cria uma ordem pendente na IQ. A página da corretora permanece interativa. Se decidir operar, confira ativo, direção, conta, valor e prazo na IQ antes de tocar. Um toque na corretora pode executar uma ordem imediatamente. O AION não toca em controles financeiros e não intercepta nem garante uma segunda confirmação da corretora.

## Consumo e privacidade

O leitor usa PixelCopy somente na área marcada, com resolução limitada a 900 × 540. Uma rodada usa até três capturas e exige novo início manual. A captura para ao sair do app ou quando o Android informa estado térmico moderado ou superior. A leitura não mantém a tela acordada. Se o aparelho aquecer, encerre a utilização. A página da corretora ainda pode consumir recursos.

A análise é local e as imagens não são salvas nem enviadas. A IQ recebe o tráfego normal da página e pode armazenar cookies de sessão no aparelho. O leitor não acessa cookies, senhas ou conteúdo da página por JavaScript. Não há permissão de acessibilidade, captura global ou serviço em segundo plano.

## Compilação

Android 10 ou posterior. Com Android Studio e SDK 35 instalados no Windows, execute **Gerar-APK.cmd**. Ele usa o Java do Android Studio e Gradle 8.11.1, verificando o SHA-256 da distribuição oficial. Exige internet para baixar as dependências de compilação. O pacote local de teste usa a assinatura de desenvolvimento gerada no computador, com depuração do aplicativo desativada.

Também é possível abrir a pasta no Android Studio e compilar o módulo app com Gradle 8.11.1 e JDK 17 ou 21. A saída fica em app/build/outputs/apk/debug/app-debug.apk. Mantenha a chave de assinatura para atualizações.

O arquivo Check.java contém testes do leitor de gráficos e não faz parte do APK.

## Teste de compilação no GitHub

A ramificação de teste gera um pacote temporário chamado AION-Android na aba Actions. O fluxo executa o teste local com dados sintéticos, verifica a assinatura do APK e imprime o SHA-256. A chave de teste é temporária e não é a chave do monitor anterior. O pacote não instala nem desativa o serviço antigo. Não há acesso a segredos da conta no fluxo de compilação.
