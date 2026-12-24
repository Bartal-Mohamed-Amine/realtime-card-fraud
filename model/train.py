"""Train the fraud model, choose how to decide, and write a small file that Java can read.

    python model/train.py payments.csv
"""
import json
import sys
from pathlib import Path

import lightgbm as lgb
import numpy as np
import pandas as pd
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import average_precision_score

HERE = Path(__file__).parent
# What a mistake costs, in dirhams. These are assumptions: change them and the decisions change with them.
HANDLING = 100      # a missed fraud costs its amount, plus the time to treat the complaint
ANGRY = 80          # refusing an honest customer: lost fees, a call to the bank, and sometimes a lost customer
TRAIN, CHOOSE = (30, 100), (100, 120)  # days. The last 30 days are the test, looked at once.


def cost(refused, fraud, amount):
    return float((amount + HANDLING)[fraud & ~refused].sum() + ANGRY * (refused & ~fraud).sum())


def describe(refused, fraud, amount, days):
    return {'cost_per_day': round(cost(refused, fraud, amount) / days), 'fraud_caught_percent': round(100 * float(refused[fraud].mean()), 1),
            'stolen_money_saved_percent': round(100 * float(amount[fraud & refused].sum() / amount[fraud].sum()), 1),
            'honest_refused_in_10000': round(1e4 * float(refused[~fraud].mean()), 1), 'refused': int(refused.sum()),
            'right_refusals_percent': round(100 * float(fraud[refused].mean()), 1) if refused.any() else None}


def limit_by_amount(amount):
    """Refuse when the expected loss is larger than the expected annoyance: p * (amount + handling) > (1 - p) * angry."""
    return ANGRY / (ANGRY + amount + HANDLING)


def main(file):
    table = pd.read_csv(file)
    names = list(table.columns[3:])
    fraud, amount, day = (table['truth'] != 'HONEST').values, table['amount'].values, table['day'].values
    part = lambda span: (day >= span[0]) & (day < span[1])
    train, choose, test = part(TRAIN), part(CHOOSE), day >= CHOOSE[1]
    model = lgb.LGBMClassifier(n_estimators=1000, learning_rate=.04, num_leaves=16, min_child_samples=150, subsample=.8, subsample_freq=1,
                               colsample_bytree=.7, reg_lambda=10, random_state=0, n_jobs=2, verbose=-1, deterministic=True, force_row_wise=True)
    model.fit(table.loc[train, names], fraud[train], eval_X=table.loc[choose, names], eval_y=fraud[choose], eval_metric='binary_logloss', callbacks=[lgb.early_stopping(60, verbose=False)])
    raw = model.predict(table[names], raw_score=True)
    # Trees learned on rare events are too shy. Two numbers, fitted on the days after training, put the chances right.
    shy = LogisticRegression(C=1e6).fit(raw[choose, None], fraud[choose])
    stretch, shift = float(shy.coef_[0, 0]), float(shy.intercept_[0])
    p = 1 / (1 + np.exp(-(stretch * raw + shift)))

    # One limit for every payment, chosen on the days between training and test
    limits = np.unique(np.quantile(p[choose], np.linspace(.98, 1, 400)))
    single = limits[np.argmin([cost(p[choose] > limit, fraud[choose], amount[choose]) for limit in limits])]
    ways = {'accept_everything': np.zeros(len(p), bool), 'rules': table['rules'].values == 1, 'model_one_limit': p > single, 'model_limit_by_amount': p > limit_by_amount(amount)}
    ways['model_or_rules'] = ways['model_limit_by_amount'] | ways['rules']
    days = int(day.max()) + 1 - CHOOSE[1]
    report = {'payments_tested': int(test.sum()), 'frauds_tested': int(fraud[test].sum()), 'fraud_percent': round(100 * float(fraud[test].mean()), 3), 'trees': int(model.best_iteration_),
              'average_precision': round(float(average_precision_score(fraud[test], p[test])), 3), 'expected_frauds': round(float(p[test].sum())), 'expected_before_correction': round(float((1 / (1 + np.exp(-raw[test]))).sum())),
              'costs': {'handling': HANDLING, 'angry_customer': ANGRY},
              'chosen_on_days_100_to_119': {way: round(cost(r[choose], fraud[choose], amount[choose]) / 20) for way, r in ways.items()},
              'test': {way: describe(r[test], fraud[test], amount[test], days) for way, r in ways.items()}}
    truth = table['truth'].values
    new = table['payments_known'].values < 10
    report['new_cards_test'] = {'payments': int((test & new).sum()), **describe(ways['model_limit_by_amount'][test & new], fraud[test & new], amount[test & new], days)}
    report['caught_by_kind_percent'] = {kind: {way: round(100 * float(ways[way][test & (truth == kind)].mean()), 1) for way in ('rules', 'model_limit_by_amount')}
                                        for kind in sorted(set(truth) - {'HONEST'})}
    print(json.dumps(report, indent=1))
    (HERE / 'report.json').write_text(json.dumps(report, indent=1) + '\n')
    gain = pd.Series(model.booster_.feature_importance('gain'), names).sort_values(ascending=False)
    print((100 * gain / gain.sum()).round(1).head(12).to_string())
    export(model, names, table.loc[test, names], p[test], stretch, shift)


def export(model, names, rows, p, stretch, shift):
    """Every tree as flat lists: which number to look at, the limit, where to go next, and the score so far."""
    trees = []
    for tree in model.booster_.dump_model(num_iteration=model.best_iteration_)['tree_info']:
        nodes = []

        def walk(node):
            me = len(nodes)
            nodes.append(None)
            if 'leaf_value' in node and 'split_feature' not in node:
                nodes[me] = [-1, 0, 0, 0, node['leaf_value']]
            else:
                assert node['decision_type'] == '<='
                left, right = walk(node['left_child']), walk(node['right_child'])
                nodes[me] = [node['split_feature'], node['threshold'], left, right, node['internal_value']]
            return me

        walk(tree['tree_structure'])
        trees.append(nodes)
    out = HERE.parent / 'src/main/resources/model.txt'
    with open(out, 'w') as f:
        f.write(' '.join(names) + '\n')
        f.write(f'{stretch!r} {shift!r} {ANGRY} {HANDLING}\n')
        for nodes in trees:
            f.write(' '.join(f'{a},{b!r},{c},{d},{v:.9g}' for a, b, c, d, v in nodes) + '\n')
    # A few payments with their score, so that a Java test can check that both sides agree
    some = np.concatenate([np.argsort(-p)[:100], np.random.default_rng(0).choice(len(p), 200, replace=False)])
    sample = rows.iloc[some].assign(expected=p[some])
    folder = HERE.parent / 'src/test/resources'
    folder.mkdir(parents=True, exist_ok=True)
    sample.to_csv(folder / 'scored.csv', index=False, float_format='%.17g')


if __name__ == '__main__':
    main(sys.argv[1])
