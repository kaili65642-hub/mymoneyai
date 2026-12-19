package com.mymoneyai.app.data

import androidx.room.*
import androidx.room.Transaction as RoomTransaction
import kotlinx.coroutines.flow.Flow

@Dao
interface FinanceDao {
    @Query("SELECT * FROM transactions ORDER BY transactionDate DESC, id DESC")
    fun observeTransactions(): Flow<List<Transaction>>

    @Query("SELECT * FROM transactions WHERE transactionDate BETWEEN :from AND :to ORDER BY transactionDate DESC, id DESC")
    fun transactionsBetween(from: String, to: String): Flow<List<Transaction>>

    @Query("SELECT * FROM transactions WHERE ABS(amountMyr - :amount) < 0.01 AND transactionDate = :date AND lower(trim(title)) = lower(trim(:title)) LIMIT 1")
    suspend fun findPossibleDuplicate(amount: Double, date: String, title: String): Transaction?

    @Insert suspend fun insertTransaction(item: Transaction): Long
    @Update suspend fun updateTransaction(item: Transaction)
    @Delete suspend fun deleteTransaction(item: Transaction)
    @Query("SELECT COALESCE(SUM(amountMyr), 0) FROM transactions WHERE relatedTransactionId = :originalId AND type = 'INCOME'")
    suspend fun totalRefundedForTransaction(originalId: Long): Double

    @Query("SELECT * FROM installment_plans ORDER BY active DESC, nextDueDate ASC")
    fun observeInstallmentPlans(): Flow<List<InstallmentPlan>>
    @Insert suspend fun insertInstallmentPlan(item: InstallmentPlan): Long
    @Update suspend fun updateInstallmentPlan(item: InstallmentPlan)
    @Delete suspend fun deleteInstallmentPlan(item: InstallmentPlan)
    @Query("SELECT * FROM installment_payments ORDER BY dueDate, installmentNumber")
    fun observeInstallmentPayments(): Flow<List<InstallmentPayment>>
    @Query("SELECT * FROM installment_payments WHERE planId = :planId ORDER BY installmentNumber")
    suspend fun installmentPaymentsForPlan(planId: Long): List<InstallmentPayment>
    @Insert suspend fun insertInstallmentPayments(items: List<InstallmentPayment>)
    /** Save a plan and all its schedule rows atomically; generated plan ID is applied to each payment. */
    @RoomTransaction
    suspend fun insertInstallmentPlanWithPayments(plan: InstallmentPlan, payments: List<InstallmentPayment>): Long {
        val planId = insertInstallmentPlan(plan)
        if (payments.isNotEmpty()) insertInstallmentPayments(payments.map { it.copy(planId = planId) })
        return planId
    }
    @Update suspend fun updateInstallmentPayment(item: InstallmentPayment)
    @Query("DELETE FROM installment_payments WHERE planId = :planId") suspend fun deletePaymentsForPlan(planId: Long)
    @Query("DELETE FROM installment_payments WHERE planId = :planId AND paidDate IS NULL")
    suspend fun deleteUnpaidPaymentsForPlan(planId: Long)

    /** Update plan details and regenerate only unpaid schedule rows, preserving payment history. */
    @RoomTransaction
    suspend fun updateInstallmentPlanWithPayments(plan: InstallmentPlan, futurePayments: List<InstallmentPayment>) {
        updateInstallmentPlan(plan)
        deleteUnpaidPaymentsForPlan(plan.id)
        if (futurePayments.isNotEmpty()) insertInstallmentPayments(futurePayments)
    }
    @Query("SELECT * FROM installment_payments WHERE paidDate IS NULL AND dueDate <= :until ORDER BY dueDate")
    suspend fun unpaidInstallmentsDueBy(until: String): List<InstallmentPayment>
    @Query("SELECT * FROM installment_plans WHERE id = :id LIMIT 1")
    suspend fun installmentPlan(id: Long): InstallmentPlan?

    @Query("SELECT * FROM fixed_expenses WHERE active = 1 ORDER BY dueDay")
    fun observeFixedExpenses(): Flow<List<FixedExpense>>
    @Query("SELECT * FROM fixed_expenses WHERE active = 1 ORDER BY dueDay")
    suspend fun allActiveFixedExpenses(): List<FixedExpense>
    @Insert suspend fun insertFixedExpense(item: FixedExpense): Long
    @Update suspend fun updateFixedExpense(item: FixedExpense)
    @Delete suspend fun deleteFixedExpense(item: FixedExpense)
    @Query("SELECT * FROM fixed_expense_occurrences WHERE yearMonth = :month ORDER BY dueDate, expenseName")
    fun observeFixedExpenseOccurrences(month: String): Flow<List<FixedExpenseOccurrence>>
    @Query("SELECT * FROM fixed_expense_occurrences WHERE yearMonth = :month ORDER BY dueDate")
    suspend fun fixedExpenseOccurrences(month: String): List<FixedExpenseOccurrence>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertFixedExpenseOccurrences(items: List<FixedExpenseOccurrence>)
    @Update suspend fun updateFixedExpenseOccurrence(item: FixedExpenseOccurrence)
    @Query("SELECT * FROM fixed_expense_occurrences WHERE id = :id LIMIT 1")
    suspend fun fixedExpenseOccurrence(id: Long): FixedExpenseOccurrence?
    @RoomTransaction
    suspend fun markFixedExpensePaid(id: Long, date: String, transaction: Transaction): Boolean {
        val current = fixedExpenseOccurrence(id) ?: return false
        if (current.paidDate != null) return false
        val txId = insertTransaction(transaction)
        updateFixedExpenseOccurrence(current.copy(paidDate = date, transactionId = txId))
        return true
    }
    @Query("SELECT * FROM fixed_expense_occurrences WHERE paidDate IS NULL AND dueDate <= :until ORDER BY dueDate")
    suspend fun unpaidFixedExpensesDueBy(until: String): List<FixedExpenseOccurrence>

    @Query("SELECT * FROM monthly_budgets WHERE yearMonth = :month")
    fun observeBudgets(month: String): Flow<List<MonthlyBudget>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveBudget(item: MonthlyBudget)

    @Query("SELECT * FROM transactions ORDER BY transactionDate, id")
    suspend fun allTransactionsForBackup(): List<Transaction>
    @Query("SELECT * FROM fixed_expenses ORDER BY id")
    suspend fun allFixedExpensesForBackup(): List<FixedExpense>
    @Query("SELECT * FROM monthly_budgets ORDER BY yearMonth, bucket")
    suspend fun allBudgetsForBackup(): List<MonthlyBudget>
    @Query("SELECT * FROM installment_plans ORDER BY id")
    suspend fun allInstallmentPlansForBackup(): List<InstallmentPlan>
    @Query("SELECT * FROM installment_payments ORDER BY planId, installmentNumber")
    suspend fun allInstallmentPaymentsForBackup(): List<InstallmentPayment>
    @Query("SELECT * FROM fixed_expense_occurrences ORDER BY yearMonth, dueDate")
    suspend fun allFixedExpenseOccurrencesForBackup(): List<FixedExpenseOccurrence>
    @Query("DELETE FROM transactions") suspend fun clearTransactions()
    @Query("DELETE FROM fixed_expenses") suspend fun clearFixedExpenses()
    @Query("DELETE FROM monthly_budgets") suspend fun clearBudgets()
    @Query("DELETE FROM installment_plans") suspend fun clearInstallmentPlans()
    @Query("DELETE FROM installment_payments") suspend fun clearInstallmentPayments()
    @Query("DELETE FROM fixed_expense_occurrences") suspend fun clearFixedExpenseOccurrences()
    @RoomTransaction
    suspend fun replaceAllForRestore(transactions: List<Transaction>, fixed: List<FixedExpense>, budgets: List<MonthlyBudget>, plans: List<InstallmentPlan>, payments: List<InstallmentPayment>, fixedOccurrences: List<FixedExpenseOccurrence>) {
        clearTransactions(); clearFixedExpenses(); clearBudgets(); clearInstallmentPlans(); clearInstallmentPayments(); clearFixedExpenseOccurrences()
        transactions.forEach { insertTransaction(it) }
        fixed.forEach { insertFixedExpense(it) }
        budgets.forEach { saveBudget(it) }
        plans.forEach { insertInstallmentPlan(it) }
        if (payments.isNotEmpty()) insertInstallmentPayments(payments)
        if (fixedOccurrences.isNotEmpty()) insertFixedExpenseOccurrences(fixedOccurrences)
    }
}
