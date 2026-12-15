import runpy
import unittest
from pathlib import Path


julgar = runpy.run_path(str(Path(__file__).resolve().parents[1]
                            / "scripts/aion-diagnostico-tracado.py"))["julgar_tracado"]


def curva(alturas):
    return [(x, 300 - alturas[x // 5]) for x in range(5 * len(alturas))]


class JulgamentoVisual(unittest.TestCase):
    def test_impulso_recuo_retomada_em_dois_sentidos(self):
        alturas = [0, 1, 2, 4, 9, 16, 22, 20, 18, 16, 14, 14, 17, 19, 22, 24, 24]
        self.assertEqual(julgar(curva(alturas))["sentido"], "SUBIDA")
        self.assertEqual(julgar(curva([-v for v in alturas]))["sentido"], "DESCIDA")

    def test_deslocamento_vertical_preserva_o_padrao(self):
        alturas = [0, 1, 2, 4, 9, 16, 22, 20, 18, 16, 14, 14, 17, 19, 22, 24, 24]
        self.assertEqual(julgar(curva([v + 50 for v in alturas]))["sentido"], "SUBIDA")

    def test_curva_sem_recuo_ou_com_oscilacao_curta(self):
        for alturas in (list(range(20)), [0, 1] * 10):
            self.assertEqual(julgar(curva(alturas))["estado"], "SEM_PADRAO")


if __name__ == "__main__":
    unittest.main()
