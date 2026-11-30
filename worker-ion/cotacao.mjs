const URL_PTAX = "https://olinda.bcb.gov.br/olinda/servico/PTAX/versao/v1/odata/CotacaoDolarPeriodo(dataInicial=@dataInicial,dataFinalCotacao=@dataFinalCotacao)";
const URL_FRANKFURTER = "https://api.frankfurter.dev/v1/latest?base=USD&symbols=BRL";
const fuso = "America/Sao_Paulo";
const dataConsulta = new Intl.DateTimeFormat("en-US", {
  timeZone: fuso, month: "2-digit", day: "2-digit", year: "numeric",
});
const horaConsulta = new Intl.DateTimeFormat("pt-BR", {
  timeZone: fuso, dateStyle: "short", timeStyle: "medium",
});
const formatarTaxa = new Intl.NumberFormat("pt-BR", {
  style: "currency", currency: "BRL", minimumFractionDigits: 4, maximumFractionDigits: 4,
});
const formatarValor = new Intl.NumberFormat("pt-BR", { style: "currency", currency: "BRL" });
const formatarDolares = new Intl.NumberFormat("pt-BR", { style: "currency", currency: "USD" });

function normalizarPedido(pedido) {
  return pedido.normalize("NFD").replace(/\p{M}/gu, "").toLowerCase();
}

export function valorEmReaisParaDolar(pedido) {
  const conversao = /\b(?:converta|converter|quanto)\s+(?:de\s+)?r\$\s*(\d{1,3}(?:\.\d{3})+|\d+)(,\d{1,2})?\s+(?:(?:comprariam|compram|dariam|dao|equivalem|valem|seriam)\s+)?(?:em|para)\s+(?:usd\b(?!\s*\/)|dolar(?:es)?\b)/g;
  const valores = [...normalizarPedido(pedido).matchAll(conversao)];
  if (valores.length !== 1) return null;
  const [, inteiro, decimal = ""] = valores[0];
  const valor = Number(inteiro.replaceAll(".", "") + decimal.replace(",", "."));
  return valor > 0 && Number.isSafeInteger(Math.round(valor * 100)) ? valor : null;
}

export function pedidoDeCotacaoDolar(pedido, reais = valorEmReaisParaDolar(pedido)) {
  const texto = normalizarPedido(pedido);
  if (/\b(?:euro|eur|iene|jpy|libra|gbp|cad|aud|peso|historico|historica|previsao|projecao|carteira|investir|futuro|turismo|paralelo|ontem|anteontem|semana passada|mes passado)\b/.test(texto)
    || /\b\d{1,2}\/\d{1,2}\b|\b20\d{2}-\d{2}-\d{2}\b/.test(texto)) return false;
  if (reais !== null) return true;
  if (/\b(?:simulacao|converter|converta)\b/.test(texto)) return false;
  return /\b(?:dolar(?:es)?|usd)\b/.test(texto)
    && /\b(?:cotacao|cambio|taxa|valor|quanto (?:vale|esta|custa)|ptax)\b|\busd\s*\/\s*brl\b/.test(texto);
}

function resumoConversao(reais, taxa) {
  if (reais === null) return "";
  return "\nSimulação sem tarifas: " + formatarValor.format(reais) + " equivalem a aproximadamente "
    + formatarDolares.format(reais / taxa) + " pela taxa de referência informada.";
}

async function obterJsonCotacao(url, fonte, fetchImpl) {
  try {
    const resposta = await fetchImpl(String(url), {
      headers: { Accept: "application/json" },
      redirect: "manual",
      signal: AbortSignal.timeout(5000),
    });
    if (resposta.ok) return await resposta.json();
    console.warn(JSON.stringify({ event: "aion.cotacao_fonte_http", fonte, status: resposta.status }));
  } catch (erro) {
    console.warn(JSON.stringify({
      event: "aion.cotacao_fonte_falhou", fonte, tipo: erro?.name,
      detalhe: String(erro?.message ?? "").slice(0, 160),
    }));
  }
  return null;
}

export async function consultarCotacaoDolar(fetchImpl = (url, opcoes) => fetch(url, opcoes), agora = new Date(), reais = null) {
  const consulta = () => "Consulta feita em " + horaConsulta.format(new Date()) + " (Brasília).";
  const diasAtras = new Date(agora.getTime() - 7 * 86400000);
  const url = new URL(URL_PTAX);
  url.search = new URLSearchParams({
    "@dataInicial": "'" + dataConsulta.format(diasAtras).replaceAll("/", "-") + "'",
    "@dataFinalCotacao": "'" + dataConsulta.format(agora).replaceAll("/", "-") + "'",
    "$format": "json",
  }).toString();
  try {
    const dados = await obterJsonCotacao(url, "ptax", fetchImpl);
    const ultimo = (Array.isArray(dados?.value) ? dados.value : []).filter(item =>
      /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}(?:\.\d+)?$/.test(item?.dataHoraCotacao)
      && Number.isFinite(item.cotacaoVenda) && item.cotacaoVenda > 0
    ).sort((a, b) => b.dataHoraCotacao.localeCompare(a.dataHoraCotacao))[0];
    if (ultimo) {
      const [dia, hora] = ultimo.dataHoraCotacao.split(" ");
      return "USD/BRL · Última PTAX de fechamento (venda): " + formatarTaxa.format(ultimo.cotacaoVenda)
        + " por US$ 1.\nBoletim de " + dia.split("-").reverse().join("/") + " às " + hora.slice(0, 8)
        + " (Brasília). " + consulta()
        + "\nFonte: Banco Central do Brasil — " + url.href
        + "\nTaxa oficial de referência diária, sem cotação intradiária em tempo real."
        + resumoConversao(reais, ultimo.cotacaoVenda);
    }
  } catch {
    // O provedor de referência diário mantém a consulta disponível quando a PTAX falha.
  }
  try {
    const dados = await obterJsonCotacao(URL_FRANKFURTER, "frankfurter", fetchImpl);
    const taxa = dados?.rates?.BRL;
    if (dados?.base === "USD" && Number.isFinite(taxa) && taxa > 0 && /^\d{4}-\d{2}-\d{2}$/.test(dados.date)) {
      return "USD/BRL · Última taxa de referência diária: " + formatarTaxa.format(taxa)
        + " por US$ 1.\nData de referência: " + dados.date.split("-").reverse().join("/")
        + ". " + consulta() + "\nFonte: Frankfurter — " + URL_FRANKFURTER
        + "\nA fonte não publica o horário da taxa nem fornece cotação em tempo real."
        + resumoConversao(reais, taxa);
    }
  } catch {
    // O chat informa a indisponibilidade sem estimar um valor.
  }
  return null;
}
