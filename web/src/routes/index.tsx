import type { RouteObject } from 'react-router'
import { BillHistoryPage } from './bill-history/BillHistoryPage'
import { BillsPage } from './bills/BillsPage'
import { HistoryPage } from './history/HistoryPage'
import { Layout } from './layout'
import { MonthPage } from './month/MonthPage'
import { NotFoundPage } from './not-found/NotFoundPage'
import { StatusPage } from './status/StatusPage'

export const routes: RouteObject[] = [
  {
    path: '/',
    element: <Layout />,
    children: [
      { index: true, element: <MonthPage /> },
      { path: 'months/:ym', element: <MonthPage /> },
      { path: 'history', element: <HistoryPage /> },
      { path: 'bills', element: <BillsPage /> },
      { path: 'bills/:id/history', element: <BillHistoryPage /> },
      { path: 'status', element: <StatusPage /> },
      { path: '*', element: <NotFoundPage /> },
    ],
  },
]
