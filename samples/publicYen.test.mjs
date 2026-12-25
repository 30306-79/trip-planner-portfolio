import { test } from 'node:test'
import assert from 'node:assert/strict'
import { publicYen } from './publicYen.ts'

test('金額がない場合は未算出と表示する', () => assert.equal(publicYen(null), '未算出'))
test('無料の予定は0円と表示する', () => assert.equal(publicYen(0), '0円'))
test('1人あたりの金額に桁区切りを入れる', () => assert.equal(publicYen(10500), '10,500円'))
